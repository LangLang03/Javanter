package cn.langlang.javanter.language;

import cn.langlang.javanter.ast.base.ASTNode;
import cn.langlang.javanter.ast.declaration.*;
import cn.langlang.javanter.ast.expression.*;
import cn.langlang.javanter.ast.misc.*;
import cn.langlang.javanter.ast.statement.*;
import cn.langlang.javanter.ast.type.Type;
import cn.langlang.javanter.ast.type.TypeArgument;
import cn.langlang.javanter.ast.type.TypeParameter;
import cn.langlang.javanter.runtime.ClassLoading;
import cn.langlang.javanter.language.LanguageService.HostSymbol;
import java.util.*;
import cn.langlang.javanter.lexer.Token;
import static cn.langlang.javanter.language.Symbols.*;
import static cn.langlang.javanter.language.TypeRef.*;
import static java.lang.reflect.Modifier.*;

/** One lexical environment. The same resolver serves analysis, cursor queries and reference binding. */
public final class TypeEngine {
    record Target(TypeRef type, boolean staticOnly) {}
    private final Symbols project;
    final Symbols active = new Symbols();
    final SourceTypes names;
    final String file, owner;
    final boolean inStatic;
    private final CompilationUnit unit;
    private final Map<String,Type> locals;
    private final Map<TypeRef,List<Member>> groups = new HashMap<>();
    private final Map<String,Class<?>> hosts = new HashMap<>();
    private List<Member> implicit;
    private final Map<String,TypeRef> lambdaLocals = new HashMap<>();
    private final Map<String,List<Member>> injected = new HashMap<>();
    private final Map<String,List<TypeRef>> injectedParents = new HashMap<>();
    private final Overloads calls = new Overloads(this);

    public TypeEngine(Symbols project, CompilationUnit unit, String file, String owner, boolean inStatic, Map<String,Type> locals) {
        this.project = project;
        this.unit = unit;
        this.file = file;
        this.owner = owner;
        this.inStatic = inStatic;
        this.locals = locals;
        names = new SourceTypes(unit);
        active.add(file,unit);
    }
    public void local(TypeDeclaration type) { active.add(file,names,type.getName(),type); }
    public Type inferred(Expression expression) {
        var t = infer(expression);
        return t == null || t.type.unknown() || t.type.equals(NULL) ? null : t.type.ast(expression.getToken());
    }
    public Type element(Expression expression) {
        var t = infer(expression);
        if (t == null) return null;
        if (t.type.dimensions()>0) return t.type.array(-1).ast(expression.getToken());
        var it = as(t.type,"java.lang.Iterable");
        return it == null || it.arguments().isEmpty() ? null : it.arguments().get(0).read().ast(expression.getToken());
    }
    Decl declaration(String name) {
        var d = active.find(name);
        if (d != null) return d;
        d = project.find(name);
        return d == null || d.file().equals(file) ? null : d;
    }
    Class<?> host(String name) {
        if (!hosts.containsKey(name)) hosts.put(name,ClassLoading.loadClassOrNull(name));
        return hosts.get(name);
    }
    static boolean primitive(String name) {
        return switch (name) {
            case "boolean","byte","short","char","int","long","float","double","void" -> true;
            default -> false;
        };
    }
    private boolean known(String name) { return declaration(name)!=null || host(name)!=null; }
    TypeRef lookup(String key) { return lookup(key,names,owner); }
    private TypeRef lookup(String key, SourceTypes context, String enclosing) {
        if (key.isEmpty() || key.equals("var") || primitive(key)) return of(key);
        if (enclosing != null) {
            if (declaration(enclosing+"."+key)!=null) return of(enclosing+"."+key);
            var decl = declaration(enclosing);
            if (decl!=null) for (var t:decl.type().getTypeParameters()) if (t.getName().equals(key)) return variable(key);
        }
        String q = context.resolve(key,this::known);
        if (declaration(q)!=null) return of(q);
        var cls = host(q);
        if (cls == null && !q.contains(".")) cls = ClassLoading.resolveCommonClass(q);
        return of(cls==null?q:cls.getName());
    }
    private TypeRef declared(String key, Decl d) { return lookup(key,d.names(),d.qualified()); }
    private Map<String,TypeRef> bindings(TypeRef ref) {
        var result = new LinkedHashMap<String,TypeRef>();
        var d = declaration(ref.name());
        int index = 0;
        if (d != null) {
            for (var p : d.type().getTypeParameters()) {
                TypeRef bound = p.getBounds().isEmpty()? OBJECT : source(p.getBounds().get(0), k -> declared(k,d));
                result.put(p.getName(), index<ref.arguments().size()?ref.arguments().get(index):bound);
                index++;
            }
        } else if (host(ref.name())!=null) {
            for (var p : host(ref.name()).getTypeParameters()) {
                result.put(p.getName(),index<ref.arguments().size()?ref.arguments().get(index):reflect(p.getBounds()[0]));
                index++;
            }
        }
        return result;
    }
    private List<TypeRef> parents(TypeRef ref) {
        var result = new ArrayList<TypeRef>();
        var bound = bindings(ref);
        var d = declaration(ref.name());
        if (d!=null) {
            for (var t:SourceTypes.parents(d.type())) result.add(source(t,k->declared(k,d)).substitute(bound));
            if (d.type() instanceof EnumDeclaration) result.add(of("java.lang.Enum").with(Collections.singletonList(ref)));
            result.add(OBJECT);
        } else {
            var c = host(ref.name());
            if (c!=null) {
                if (c.getGenericSuperclass()!=null) result.add(reflect(c.getGenericSuperclass()).substitute(bound));
                for (var p:c.getGenericInterfaces()) result.add(reflect(p).substitute(bound));
            }
        }
        return result;
    }
    /** Project a derived type onto the requested base, substituting at every inheritance edge. */
    TypeRef as(TypeRef ref, String name) {
        if (ref.name().equals(name)) return ref;
        if (name.equals(OBJECT.name()) && !primitive(ref.name())) return OBJECT;
        if (host(ref.name())!=null && host(name)!=null && !host(name).isAssignableFrom(host(ref.name()))) return null;
        var todo = new ArrayDeque<TypeRef>();
        var seen = new HashSet<String>();
        todo.add(ref);
        while (!todo.isEmpty()) {
            var item = todo.remove();
            if (item.name().equals(name)) return item;
            if (seen.add(item.name())) todo.addAll(parents(item));
        }
        return null;
    }
    List<Member> members(TypeRef ref) {
        ref = ref.read();
        var result = groups.get(ref);
        if (result!=null) return result;
        result = new ArrayList<>();
        groups.put(ref,result);
        if (ref.dimensions()>0) {
            result.add(Symbols.value("length",Kind.FIELD,of("int"),PUBLIC,ref.name(),null));
            result.addAll(Symbols.members(Object.class));
        } else collect(ref,result,new HashSet<>());
        return result;
    }
    /** Models the body of an anonymous class so `this` inside it keeps its own members. */
    void injectAnonymous(String name,String parent,List<ASTNode> body) {
        var members = new ArrayList<Member>();
        for (var node : body) {
            if (node instanceof FieldDeclaration field) {
                members.add(Symbols.value(field.getName(),Kind.FIELD,localType(field.getType()),
                        field.getModifiers(),name,field.getToken(),field.getJavadoc()));
            } else if (node instanceof MethodDeclaration method) {
                var bounds = new LinkedHashMap<String,List<TypeRef>>();
                for (var parameter : method.getTypeParameters()) bounds.put(parameter.getName(),Collections.emptyList());
                var parameters = new ArrayList<TypeRef>();
                for (var parameter : method.getParameters()) {
                    var type = localType(parameter.getType());
                    parameters.add(parameter.isVarArgs() ? type.array(1) : type);
                }
                members.add(new Member(method.getName(),Kind.METHOD,localType(method.getReturnType()),parameters,
                        method.isVarArgs(),method.getModifiers(),bounds,name,method.getToken(),null,method.getJavadoc()));
            }
        }
        injected.put(name,members);
        injectedParents.put(name,parent==null?Collections.emptyList():Collections.singletonList(of(parent)));
    }
    private void collect(TypeRef ref,List<Member> result,Set<String> seen) {
        if (!seen.add(ref.name())) return;
        var members = injected.get(ref.name());
        if (members != null) {
            result.addAll(members);
            for (var parent : injectedParents.getOrDefault(ref.name(),Collections.emptyList()))
                collect(parent,result,seen);
            return;
        }
        var d = declaration(ref.name());
        if (d==null) {
            var cls = host(ref.name());
            if (cls==null) return;
            var owners = new HashMap<String,Map<String,TypeRef>>();
            for (var m:Symbols.members(cls)) {
                var binding = owners.computeIfAbsent(m.owner(),key -> {
                    var base = as(ref,key);
                    return base == null ? Collections.emptyMap() : bindings(base);
                });
                result.add(m.bind(binding));
            }
            return;
        }
        var binding = bindings(ref);
        for (var m:Symbols.declared(d,k->declared(k,d))) {
            if (isPrivate(m.flags()) && !ref.name().equals(owner)) continue;
            if (!isPublic(m.flags()) && !d.names().packageName().equals(names.packageName()) &&
                    !(isProtected(m.flags()) && owner!=null && as(of(owner),ref.name())!=null)) continue;
            result.add(m.bind(binding));
        }
        for (var parent:parents(ref)) collect(parent,result,seen);
    }
    List<Member> implicit() {
        if (implicit!=null) return implicit;
        implicit = new ArrayList<>();
        if (owner!=null) for (var m:members(of(owner))) if (!inStatic || isStatic(m.flags())) implicit.add(m);
        for (var imp:unit.getImports()) if (imp.isStatic()) {
            for (var m:members(of(imp.ownerName()))) if (isStatic(m.flags()) &&
                    (imp.isAsterisk() || m.name().equals(imp.memberName()))) implicit.add(m);
        }
        for (var cls:new Class<?>[]{System.class,Math.class})
            for (var m:Symbols.members(cls)) if (isStatic(m.flags())) implicit.add(m);
        return implicit;
    }
    TypeRef localType(Type t) { return source(t,this::lookup); }
    TypeRef typeRef(String name) { return lookup(name); }
    boolean assignable(TypeRef from,TypeRef to) { return to != null && from != null && calls.accepts(to,from,true); }
    /** Union of the parameter types the visible overloads expect at one argument slot. */
    TypeRef parameterType(MethodInvocationExpression call,int index) {
        if (call == null || index < 0) return null;
        TypeRef result = null;
        boolean mixed = false;
        for (var method : callable(call)) {
            if (method.arity() == 0 || index >= method.arity() && !method.varargs()) continue;
            var parameter = method.params().get(Math.min(index,method.arity()-1));
            if (parameter.unknown()) continue;
            if (result == null) result = parameter;
            else if (!result.equals(parameter)) {
                var common = calls.common(result,parameter);
                // Overloads that only agree on Object cannot guide a completion.
                if (common.unknown() || common.equals(OBJECT)) mixed = true;
                else result = common;
            }
        }
        return mixed ? null : result;
    }
    /** Overloads with a method of this name that match the receiver kind. */
    List<Member> callable(MethodInvocationExpression call) {
        var target = infer(call.getTarget());
        var methods = target == null ? implicit() : members(target.type());
        var result = new ArrayList<Member>();
        for (var method : methods) {
            if (!method.isMethod() || !method.name().equals(call.getMethodName())) continue;
            if (target != null && target.staticOnly != java.lang.reflect.Modifier.isStatic(method.flags())) continue;
            result.add(method);
        }
        return result;
    }
    boolean acceptsArgument(Member method,Expression argument,int index) {
        if (method.arity() == 0) return false;
        var parameter = method.params().get(Math.min(index,method.arity()-1));
        return calls.accepts(parameter,expression(argument),true);
    }
    /** True when the overload has a slot for this argument index and earlier arguments fit. */
    boolean acceptsPrefix(Member method,MethodInvocationExpression call,int active) {
        if (method.arity() == 0) return active == 0;
        if (!method.varargs() && active >= method.arity()) return false;
        for (int i=0;i<active && i<call.getArguments().size();i++)
            if (!acceptsArgument(method,call.getArguments().get(i),i)) return false;
        return true;
    }
    /** Rendered constructors for `new Type(` signature help, filtered by argument slot. */
    List<String> constructorLabels(Type type,int active) {
        var ref = localType(type);
        var labels = new ArrayList<String>();
        var decl = declaration(ref.name());
        if (decl != null) {
            if (decl.type() instanceof ClassDeclaration cls) {
                for (var constructor : cls.getConstructors()) {
                    if (!acceptsArity(constructor.getParameters().size(),active,false)) continue;
                    labels.add(constructor.getName()+"("+parameters(constructor.getParameters())+")");
                }
                if (cls.getConstructors().isEmpty() && acceptsArity(0,active,false))
                    labels.add(ref.display(true)+"()");
            } else if (decl.type() instanceof RecordDeclaration record) {
                if (!acceptsArity(record.getComponents().size(),active,false))
                    return labels;
                var params = new StringJoiner(", ");
                for (var component : record.getComponents())
                    params.add(component.getType() == null ? "Object" : localType(component.getType()).display(true));
                labels.add(record.getName()+"("+params+")");
            }
        } else {
            var cls = host(ref.name());
            if (cls != null) for (var constructor : cls.getConstructors()) {
                if (!acceptsArity(constructor.getParameterCount(),active,constructor.isVarArgs())) continue;
                labels.add(cls.getSimpleName()+"("+parameters(constructor)+")");
            }
        }
        return labels;
    }
    private static boolean acceptsArity(int arity,int active,boolean varargs) {
        if (arity == 0) return active == 0;
        return varargs || active < arity;
    }
    private static String parameters(List<ParameterDeclaration> parameters) {
        var text = new StringJoiner(", ");
        for (var parameter : parameters) {
            var type = parameter.getType();
            var name = type == null ? "Object" : type.getName()+brackets(type.getArrayDimensions());
            if (parameter.isVarArgs() && name.endsWith("[]")) name = name.substring(0,name.length()-2)+"...";
            text.add(name);
        }
        return text.toString();
    }
    private static String parameters(java.lang.reflect.Constructor<?> constructor) {
        var text = new StringJoiner(", ");
        var types = constructor.getGenericParameterTypes();
        for (int i=0;i<types.length;i++) {
            var name = TypeRef.reflect(types[i]).display(true);
            if (constructor.isVarArgs() && i==types.length-1 && name.endsWith("[]"))
                name = name.substring(0,name.length()-2)+"...";
            text.add(name);
        }
        return text.toString();
    }
    private static String brackets(int dimensions) {
        var text = new StringBuilder();
        for (int i=0;i<dimensions;i++) text.append("[]");
        return text.toString();
    }

    // ------------------------------------------------------------------
    // Generic validation. The analyzer calls these with the same resolver it
    // uses for analysis, so type arguments, bounds, wildcards and inheritance
    // are checked on the substituted types rather than on erased names.
    // ------------------------------------------------------------------

    /** Null when the type arguments are valid; otherwise a diagnostic message. */
    public String typeArgumentProblem(Type type) {
        if (type == null || type.getTypeArguments().isEmpty()) return null;
        var resolved = lookup(type.getName());
        var declaration = declaration(resolved.name());
        List<String> names = new ArrayList<>();
        List<List<TypeRef>> bounds = new ArrayList<>();
        if (declaration != null) {
            for (var parameter : declaration.type().getTypeParameters()) {
                names.add(parameter.getName());
                bounds.add(map(parameter.getBounds(), bound -> source(bound, key -> declared(key,declaration))));
            }
        } else {
            var host = host(resolved.name());
            if (host == null) return null;
            if (host.getTypeParameters().length == 0) return "'"+type.getName()+"' is not a generic type";
            for (var parameter : host.getTypeParameters()) {
                names.add(parameter.getName());
                bounds.add(map(Arrays.asList(parameter.getBounds()),TypeRef::reflect));
            }
        }
        if (names.size() != type.getTypeArguments().size())
            return "Wrong number of type arguments for '"+type.getName()+"': expected "
                    +names.size()+", got "+type.getTypeArguments().size();
        var arguments = type.getTypeArguments();
        var bindings = new LinkedHashMap<String,TypeRef>();
        for (int i=0;i<arguments.size();i++) bindings.put(names.get(i),argumentType(arguments.get(i)));
        for (int i=0;i<arguments.size();i++) {
            var argument = arguments.get(i);
            if (argument.getWildcardKind() == TypeArgument.WildcardKind.NONE
                    && argument.getType() != null && !argument.getType().isArray()
                    && primitive(argument.getType().getName()))
                return "Primitive type arguments are not allowed: '"+argument.getType().getName()+"'";
            var value = argumentType(argument);
            for (var bound : bounds.get(i)) {
                var limit = bound.substitute(bindings);
                if (containsVariable(limit)) continue;
                if (argument.getWildcardKind() == TypeArgument.WildcardKind.EXTENDS) {
                    if (!subtype(value,limit))
                        return "Type argument '"+value.display(true)+"' is not within bound '"+limit.display(true)+"'";
                } else if (argument.getWildcardKind() != TypeArgument.WildcardKind.NONE) {
                    // `?` and `? super X` both have Object as their upper bound.
                    if (!limit.equals(OBJECT))
                        return "Wildcard type argument is not within bound '"+limit.display(true)+"'";
                } else if (!subtype(value,limit)) {
                    return "Type argument '"+value.display(true)+"' is not within bound '"+limit.display(true)+"'";
                }
            }
        }
        return null;
    }

    /** Null when explicit method type arguments match the overloads; otherwise a message. */
    public String methodTypeArgumentProblem(MethodInvocationExpression call) {
        var arguments = call.getTypeArguments();
        if (arguments.isEmpty()) return null;
        var methods = callable(call);
        if (methods.isEmpty()) return null;
        boolean arity = false;
        for (var method : methods) {
            var bounds = method.bounds();
            if (bounds.size() != arguments.size()) continue;
            arity = true;
            var bindings = new LinkedHashMap<String,TypeRef>();
            int index = 0;
            for (var name : bounds.keySet()) bindings.put(name,argumentType(arguments.get(index++)));
            boolean fits = true;
            for (var entry : bounds.entrySet()) {
                for (var bound : entry.getValue()) {
                    var limit = bound.substitute(bindings);
                    if (containsVariable(limit)) continue;
                    if (!subtype(bindings.get(entry.getKey()),limit)) { fits = false; break; }
                }
                if (!fits) break;
            }
            if (fits) return null;
        }
        return arity ? "Type arguments for '"+call.getMethodName()+"' are not within bounds"
                : "Wrong number of type arguments for '"+call.getMethodName()+"'";
    }

    /** Null when a generic call has an applicable overload; otherwise a message. */
    public String callProblem(MethodInvocationExpression call) {
        var methods = callable(call);
        if (methods.isEmpty()) return null;
        boolean generic = false;
        for (var method : methods) {
            if (!method.bounds().isEmpty()) { generic = true; break; }
            if (method.params().stream().anyMatch(type -> !type.arguments().isEmpty() || type.variable())) {
                generic = true;
                break;
            }
            var declaring = declaration(method.owner());
            if (declaring != null && !declaring.type().getTypeParameters().isEmpty()) { generic = true; break; }
            var host = host(method.owner());
            if (host != null && host.getTypeParameters().length > 0) { generic = true; break; }
        }
        if (!generic) return null;
        if (select(call) != null) return null;
        var target = infer(call.getTarget());
        if (calls.anyViable(methods,target,call)) return null;
        if (!arityMatches(methods,call.getArguments().size())) return null;
        for (var argument : call.getArguments()) if (expression(argument).unknown()) return null;
        // Only report when a candidate's parameters are concrete; JDK signatures full of
        // method type variables and wildcards are resolved by the runtime, not here.
        boolean checkable = false;
        var explicit = call.getTypeArguments();
        for (var method : methods) {
            int size = call.getArguments().size();
            if (!(method.varargs() ? size >= method.arity()-1 : size == method.arity())) continue;
            var methodBindings = new LinkedHashMap<String,TypeRef>();
            if (!explicit.isEmpty() && method.bounds().size() == explicit.size()) {
                int index = 0;
                for (var name : method.bounds().keySet()) methodBindings.put(name,argumentType(explicit.get(index++)));
            }
            boolean concrete = true;
            for (int i=0;i<size;i++) {
                var parameter = method.params().get(Math.min(i,method.arity()-1)).substitute(methodBindings);
                if (containsVariable(parameter)) { concrete = false; break; }
            }
            if (concrete) { checkable = true; break; }
        }
        if (!checkable) return null;
        return "No applicable overload of '"+call.getMethodName()+"' for these argument types";
    }

    /** Null when a generic constructor invocation matches; otherwise a message. */
    public String constructorProblem(NewObjectExpression node) {
        if (node.getType().getTypeArguments().isEmpty()) return null;
        var type = localType(node.getType());
        var bindings = bindings(type);
        List<List<TypeRef>> constructors = new ArrayList<>();
        List<Boolean> varargs = new ArrayList<>();
        var declaration = declaration(type.name());
        if (declaration != null) {
            if (declaration.type() instanceof ClassDeclaration cls) {
                for (var constructor : cls.getConstructors()) {
                    constructors.add(map(constructor.getParameters(),
                            parameter -> source(parameter.getType(), key -> declared(key,declaration)).substitute(bindings)));
                    varargs.add(false);
                }
            } else if (declaration.type() instanceof RecordDeclaration record) {
                constructors.add(map(record.getComponents(),
                        component -> source(component.getType(), key -> declared(key,declaration)).substitute(bindings)));
                varargs.add(false);
            } else {
                return null;
            }
            if (constructors.isEmpty() && !node.getArguments().isEmpty())
                return "No constructor for '"+type.display(true)+"' taking "+node.getArguments().size()+" arguments";
        } else {
            var host = host(type.name());
            if (host == null) return null;
            for (var constructor : host.getConstructors()) {
                constructors.add(map(Arrays.asList(constructor.getGenericParameterTypes()),
                        parameter -> TypeRef.reflect(parameter).substitute(bindings)));
                varargs.add(constructor.isVarArgs());
            }
        }
        if (constructors.isEmpty()) {
            return node.getArguments().isEmpty() ? null
                    : "No constructor for '"+type.display(true)+"' taking "+node.getArguments().size()+" arguments";
        }
        boolean arity = false;
        for (int i=0;i<constructors.size();i++) {
            var parameters = constructors.get(i);
            int size = node.getArguments().size();
            if (varargs.get(i) ? size < parameters.size()-1 : size != parameters.size()) continue;
            arity = true;
            boolean fits = true;
            for (int j=0;j<size;j++) {
                var parameter = parameters.get(Math.min(j,parameters.size()-1));
                if (!assignmentCompatible(expression(node.getArguments().get(j)),parameter)) {
                    fits = false;
                    break;
                }
            }
            if (fits) return null;
        }
        return arity ? "Constructor arguments do not match '"+type.display(true)+"'"
                : "No constructor for '"+type.display(true)+"' taking "+node.getArguments().size()+" arguments";
    }

    /** Null when the initializer is assignable to the declared type; otherwise a message. */
    public String assignmentProblem(Type target, Expression value) {
        if (target == null || value == null) return null;
        if (targetDependent(value)) return null;
        var to = localType(target);
        var from = expression(value);
        if (!generic(to) && !generic(from) && !genericExpression(value)) return null;
        return assignmentMessage(from,to);
    }

    /** Null when an assignment target accepts the value; otherwise a message. */
    public String assignmentProblem(Expression target, Expression value) {
        if (target == null || value == null) return null;
        if (targetDependent(value)) return null;
        var to = expression(target);
        var from = expression(value);
        if (!generic(to) && !generic(from) && !genericReceiver(target) && !genericExpression(value)) return null;
        return assignmentMessage(from,to);
    }

    // A generic method without explicit type arguments can be inferred from the
    // assignment target (Optional.empty(), Collections.emptyList()) or from a nested
    // generic call (Collectors.toList()), so leave those alone.
    private boolean targetDependent(Expression value) {
        if (!(value instanceof MethodInvocationExpression call) || !call.getTypeArguments().isEmpty()) return false;
        for (var argument : call.getArguments())
            if (argument instanceof MethodInvocationExpression nested && !callable(nested).isEmpty()
                    && callable(nested).stream().anyMatch(method -> !method.bounds().isEmpty()))
                return true;
        for (var method : callable(call)) {
            if (method.bounds().isEmpty()) continue;
            var inferable = new HashSet<String>();
            for (var parameter : method.params()) collectVariables(parameter,inferable);
            for (var name : method.bounds().keySet()) if (!inferable.contains(name)) return true;
        }
        return false;
    }

    private static void collectVariables(TypeRef type,Set<String> names) {
        if (type == null) return;
        if (type.variable()) { names.add(type.name()); return; }
        for (var argument : type.arguments()) collectVariables(argument,names);
    }

    private boolean genericExpression(Expression value) {
        if (value instanceof MethodInvocationExpression call) {
            var target = infer(call.getTarget());
            if (target != null && genericOrInherited(target.type())) return true;
            for (var method : callable(call)) if (!method.bounds().isEmpty()) return true;
            return false;
        }
        if (value instanceof FieldAccessExpression field) return genericOrInherited(expression(field.getTarget()));
        if (value instanceof ArrayAccessExpression array) return genericOrInherited(expression(array.getArray()));
        if (value instanceof NewObjectExpression creation)
            return !creation.getType().getTypeArguments().isEmpty()
                    || genericOrInherited(localType(creation.getType()));
        return false;
    }

    private String assignmentMessage(TypeRef from,TypeRef to) {
        if (from == null || to == null || from.unknown() || to.unknown()) return null;
        if (assignmentCompatible(from,to)) return null;
        return "Cannot assign '"+from.display(true)+"' to '"+to.display(true)+"'";
    }

    private TypeRef argumentType(TypeArgument argument) {
        if (argument == null) return OBJECT;
        if (argument.getBoundType() != null) return localType(argument.getBoundType());
        if (argument.getType() != null) return localType(argument.getType());
        return OBJECT;
    }

    private static boolean generic(TypeRef type) {
        return type != null && (!type.arguments().isEmpty() || type.variable());
    }

    private boolean genericReceiver(Expression target) {
        if (target instanceof FieldAccessExpression field) return genericOrInherited(expression(field.getTarget()));
        if (target instanceof ArrayAccessExpression array) return genericOrInherited(expression(array.getArray()));
        return false;
    }

    private boolean genericOrInherited(TypeRef type) {
        return generic(type) || hasGenericAncestor(type,new HashSet<>());
    }

    private boolean hasGenericAncestor(TypeRef type,Set<String> seen) {
        if (type == null || type.unknown() || !seen.add(type.name())) return false;
        var declaration = declaration(type.name());
        if (declaration != null && !declaration.type().getTypeParameters().isEmpty()) return true;
        var host = host(type.name());
        if (host != null && host.getTypeParameters().length > 0) return true;
        for (var parent : parents(type)) if (hasGenericAncestor(parent,seen)) return true;
        return false;
    }

    private static boolean containsVariable(TypeRef type) {
        if (type == null) return false;
        if (type.variable()) return true;
        for (var argument : type.arguments()) if (containsVariable(argument)) return true;
        return false;
    }

    private boolean assignmentCompatible(TypeRef from,TypeRef to) {
        if (from == null || to == null || from.unknown() || to.unknown()) return true;
        if (from.equals(NULL)) return to.dimensions() > 0 || !primitive(to.name());
        if (to.variable() || from.variable()) return true;
        if (to.dimensions() > 0 || from.dimensions() > 0) {
            if (to.dimensions() == 0) return to.name().equals(OBJECT.name())
                    || to.name().equals("java.lang.Cloneable") || to.name().equals("java.io.Serializable");
            if (from.dimensions() != to.dimensions()) return false;
            if (from.dimensions() == 1 && (primitive(from.name()) || primitive(to.name())))
                return from.equals(to);
            return assignmentCompatible(from.array(-1),to.array(-1));
        }
        if (primitive(to.name())) {
            if (primitive(from.name())) return Overloads.widens(from.name(),to.name());
            var unboxed = Overloads.unbox(from);
            return !unboxed.equals(from) && Overloads.widens(unboxed.name(),to.name());
        }
        if (primitive(from.name())) return assignmentCompatible(Overloads.box(from),to);
        var projected = as(from,to.name());
        if (projected == null) return false;
        if (to.arguments().isEmpty() || projected.arguments().isEmpty()) return true;
        // Raw to parameterized is an unchecked conversion, e.g. `new ArrayList<>()`.
        if (from.arguments().isEmpty()) return true;
        if (projected.arguments().size() != to.arguments().size()) return true;
        for (int i=0;i<to.arguments().size();i++)
            if (!containsArgument(to.arguments().get(i),projected.arguments().get(i))) return false;
        return true;
    }

    private boolean containsArgument(TypeRef expected,TypeRef actual) {
        if (expected.variance() == Variance.ANY) return true;
        if (actual.variable() || expected.variable()) return true;
        if (expected.variance() == Variance.EXTENDS) return subtype(actual.read(),expected.read());
        if (expected.variance() == Variance.SUPER) return subtype(expected.read(),actual.read());
        return expected.equals(actual);
    }

    private boolean subtype(TypeRef from,TypeRef to) {
        if (from == null || to == null || from.unknown() || to.unknown()) return true;
        if (from.variable() || to.variable()) return true;
        if (to.dimensions() > 0 || from.dimensions() > 0) {
            if (to.dimensions() == 0) return to.name().equals(OBJECT.name())
                    || to.name().equals("java.lang.Cloneable") || to.name().equals("java.io.Serializable");
            if (from.dimensions() != to.dimensions()) return false;
            if (from.dimensions() == 1 && (primitive(from.name()) || primitive(to.name())))
                return from.equals(to);
            return subtype(from.array(-1),to.array(-1));
        }
        if (primitive(to.name())) return primitive(from.name()) && Overloads.widens(from.name(),to.name());
        if (primitive(from.name())) from = Overloads.box(from);
        var projected = as(from,to.name());
        if (projected == null) return false;
        if (to.arguments().isEmpty() || projected.arguments().isEmpty()) return true;
        if (projected.arguments().size() != to.arguments().size()) return true;
        for (int i=0;i<to.arguments().size();i++)
            if (!containsArgument(to.arguments().get(i),projected.arguments().get(i))) return false;
        return true;
    }

    private static boolean arityMatches(List<Member> methods,int size) {
        for (var method : methods)
            if (method.varargs() ? size >= method.arity()-1 : size == method.arity()) return true;
        return false;
    }

    Target resolve(String id) {
        if (id.isEmpty()) return null;
        if (lambdaLocals.containsKey(id)) return new Target(lambdaLocals.get(id),false);
        if (locals.containsKey(id)) return new Target(localType(locals.get(id)),false);
        for (var m:implicit()) if (!m.isMethod() && m.name().equals(id)) return value(m);
        var q = lookup(id);
        return known(q.name()) ? new Target(q,true) : null;
    }
    private Target value(Member m) {
        boolean cls = m.kind()==Kind.CLASS || m.kind()==Kind.INTERFACE || m.kind()==Kind.ENUM;
        return new Target(m.type().read(),cls);
    }
    TypeRef expression(Expression e) { var t = infer(e); return t==null ? UNKNOWN : t.type; }
    Target infer(Expression e) {
        if (e==null) return null;
        if (e instanceof IdentifierExpression id) return resolve(id.getName());
        if (e instanceof ThisExpression self && !inStatic && owner!=null)
            return new Target(self.getClassName()==null?of(owner):lookup(self.getClassName()),false);
        if (e instanceof SuperExpression && !inStatic && owner!=null) {
            var d = declaration(owner);
            if (d!=null && d.type() instanceof ClassDeclaration c && c.getSuperClass()!=null)
                return new Target(localType(c.getSuperClass()),false);
            var injectedParent = injectedParents.get(owner);
            if (injectedParent != null && !injectedParent.isEmpty())
                return new Target(injectedParent.get(0).read(),false);
            return new Target(OBJECT,false);
        }
        if (e instanceof LiteralExpression literal) {
            Object v = literal.getValue();
            return new Target(v==null?NULL:Overloads.unbox(reflect(v.getClass())),false);
        }
        if (e instanceof ClassLiteralExpression c) return new Target(of("java.lang.Class").with(Collections.singletonList(Overloads.box(localType(c.getType())))),false);
        if (e instanceof NewObjectExpression n) return new Target(calls.construct(localType(n.getType()),n),false);
        if (e instanceof NewArrayExpression a) return new Target(localType(a.getElementType()).array(Math.max(1,a.getDimensions().size())),false);
        if (e instanceof CastExpression c) return new Target(localType(c.getType()),false);
        if (e instanceof ParenthesizedExpression p) return infer(p.getExpression());
        if (e instanceof ArrayAccessExpression a) {
            var array = expression(a.getArray());
            if (array.dimensions()>0) return new Target(array.array(-1).read(),false);
        }
        if (e instanceof FieldAccessExpression field) {
            var base = infer(field.getTarget());
            if (base!=null) {
                for (var m:members(base.type)) if (!m.isMethod() && m.name().equals(field.getFieldName()) &&
                        base.staticOnly==isStatic(m.flags())) return value(m);
            } else return resolve(dotted(field));
        }
        if (e instanceof MethodInvocationExpression call) {
            var selected = select(call);
            if (selected!=null) return new Target(selected.result().read(),false);
        }
        if (e instanceof UnaryExpression u) return infer(u.getOperand());
        if (e instanceof AssignmentExpression a) return infer(a.getTarget());
        if (e instanceof InstanceOfExpression) return new Target(of("boolean"),false);
        if (e instanceof TernaryExpression t) return new Target(calls.common(expression(t.getTrueExpression()),expression(t.getFalseExpression())),false);
        if (e instanceof SwitchExpression switchExpression) return new Target(switchResult(switchExpression),false);
        if (e instanceof BinaryExpression b) {
            var left = expression(b.getLeft()); var right = expression(b.getRight());
            var t = switch (b.getOperator()) {
                case AND,OR,EQ,NE,LT,GT,LE,GE -> of("boolean");
                case LSHIFT,RSHIFT,URSHIFT -> of(left.name().equals("long")?"long":"int");
                default -> Overloads.numeric(left,right);
            };
            return new Target(t,false);
        }
        return null;
    }
    TypeRef lambdaResult(LambdaExpression lambda,List<TypeRef> arguments) {
        var original = new HashMap<>(lambdaLocals);
        try {
            for (int i=0;i<arguments.size();i++) lambdaLocals.put(lambda.getParameters().get(i).getName(),arguments.get(i));
            if (lambda.getBody() instanceof Expression expr) return expression(expr);
            if (lambda.getBody() instanceof cn.langlang.javanter.ast.statement.BlockStatement block) {
                for (var s:block.getStatements()) if (s instanceof cn.langlang.javanter.ast.statement.ReturnStatement ret)
                    return expression(ret.getExpression());
            }
            return UNKNOWN;
        } finally {
            lambdaLocals.clear();
            lambdaLocals.putAll(original);
        }
    }
    /** Common result type of a switch expression's case bodies. */
    private TypeRef switchResult(SwitchExpression node) {
        var saved = new HashMap<>(lambdaLocals);
        TypeRef result = null;
        try {
            for (var switchCase : node.getCases()) {
                lambdaLocals.clear();
                lambdaLocals.putAll(saved);
                for (var label : switchCase.getLabels()) bindPatterns(label);
                var type = caseValue(switchCase.getBody());
                if (!type.unknown()) result = result==null ? type : calls.common(result,type);
            }
        } finally {
            lambdaLocals.clear();
            lambdaLocals.putAll(saved);
        }
        return result==null ? UNKNOWN : result;
    }
    private void bindPatterns(CaseLabel label) {
        for (var pattern : label.getPatterns()) bindPattern(pattern);
    }
    private void bindPattern(Pattern pattern) {
        if (pattern.isRecordPattern()) {
            for (var component : pattern.getComponents()) bindPattern(component);
        } else if (pattern.getVariableName() != null) {
            lambdaLocals.put(pattern.getVariableName(),localType(pattern.getType()));
        }
    }
    private TypeRef caseValue(ASTNode body) {
        if (body instanceof Expression expr) return expression(expr);
        if (body instanceof BlockStatement block) {
            TypeRef result = null;
            for (var statement : block.getStatements()) {
                if (statement instanceof YieldStatement yield && yield.getValue() != null) {
                    var type = expression(yield.getValue());
                    if (!type.unknown()) result = result==null ? type : calls.common(result,type);
                }
            }
            return result==null ? UNKNOWN : result;
        }
        return UNKNOWN;
    }
    public List<Type> lambdaParameters(MethodInvocationExpression call,int argument) {
        var match = select(call);
        if (match==null || argument>=match.params().size()) return Collections.emptyList();
        var sam = calls.functional(match.params().get(argument));
        return sam==null?Collections.emptyList():map(sam.params(),p -> p.variant(Variance.EXACT).ast(call.getToken()));
    }
    public CallBinding binding(MethodInvocationExpression call) {
        var match = select(call);
        if (match==null || match.method().token()==null) return null;
        var d = declaration(match.method().owner());
        if (d==null) return null;
        List<MethodDeclaration> methods;
        if (d.type() instanceof ClassDeclaration c) methods=c.getMethods();
        else if (d.type() instanceof EnumDeclaration e) methods=e.getMethods();
        else if (d.type() instanceof RecordDeclaration r) methods=r.getMethods();
        else if (d.type() instanceof InterfaceDeclaration i) methods=i.getMethods();
        else return null;
        for (var m:methods) if (m.getToken()==match.method().token()) return new CallBinding(d.qualified(),m);
        return null;
    }
    /** A binding is either a source token or a host declaration, never a spelling match. */
    public record Definition(Token token, HostSymbol host) {}
    private static final Definition UNRESOLVED = new Definition(null,null);
    public Definition typeDefinition(String name) {
        String qualified = lookup(name).name();
        var decl = declaration(qualified);
        if (decl!=null) return new Definition(decl.type().getToken(),null);
        var cls = host(qualified);
        return cls==null ? UNRESOLVED : new Definition(null,new HostSymbol(cls,null,null));
    }
    private Definition memberDefinition(Member member) {
        if (member.token()!=null) return new Definition(member.token(),null);
        var method = member.hostMethod();
        if (method!=null) return new Definition(null,new HostSymbol(method.getDeclaringClass(),null,method));
        if (member.isMethod()) return UNRESOLVED;
        if (value(member).staticOnly) return typeDefinition(member.type().name());
        Class<?> cls = host(member.owner());
        return cls==null ? UNRESOLVED : new Definition(null,new HostSymbol(cls,member.name(),null));
    }
    public Definition methodDefinition(MethodInvocationExpression call) {
        var selected = select(call);
        return selected==null ? UNRESOLVED : memberDefinition(selected.method());
    }
    public Token methodToken(MethodInvocationExpression call) { return methodDefinition(call).token(); }
    public Token definition(Expression receiver,String name) { return valueDefinition(receiver,name).token(); }
    public Definition valueDefinition(Expression receiver,String name) {
        var target = infer(receiver);
        if (receiver!=null && target==null) {
            String base = dotted(receiver);
            return base.isEmpty() ? UNRESOLVED : typeDefinition(base+"."+name);
        }
        if (target!=null && target.type.dimensions()>0 && name.equals("length")) return UNRESOLVED;
        for (var m:target==null?implicit():members(target.type)) {
            if (!m.isMethod() && m.name().equals(name) && (target==null || target.staticOnly==isStatic(m.flags())))
                return memberDefinition(m);
        }
        return target==null ? typeDefinition(name) : UNRESOLVED;
    }
    Overloads.Match select(MethodInvocationExpression call) {
        var target = infer(call.getTarget());
        if (target==null && call.getTarget()!=null) return null;
        return calls.select(target==null?implicit():members(target.type),target,call);
    }
    private static String dotted(Expression expression) {
        if (expression instanceof IdentifierExpression id) return id.getName();
        if (expression instanceof FieldAccessExpression f) {
            String base = dotted(f.getTarget());
            if (!base.isEmpty()) return base+"."+f.getFieldName();
        }
        return "";
    }
}
