package cn.langlang.javanter.language;

import cn.langlang.javanter.analyzer.CursorScope;
import cn.langlang.javanter.ast.expression.Expression;
import cn.langlang.javanter.ast.expression.MethodInvocationExpression;
import cn.langlang.javanter.ast.expression.NewObjectExpression;
import cn.langlang.javanter.ast.expression.ParenthesizedExpression;
import cn.langlang.javanter.ast.misc.CompilationUnit;
import cn.langlang.javanter.lexer.*;
import cn.langlang.javanter.parser.*;
import java.util.*;
import static cn.langlang.javanter.lexer.TokenType.*;

/** Replace the word under the caret with an identifier in a private parse only. */
record CompletionSite(String prefix, int start, int end, int importAt, boolean importing,
                      boolean member, boolean reference, boolean annotation, boolean type, boolean catchType,
                      boolean throwsType, boolean implementsType, boolean caseLabel, String qualifier, String expected,
                      MethodInvocationExpression call, NewObjectExpression creation, int argument,
                      CompilationUnit unit, CursorScope scope) {
    TypeEngine engine(Symbols project, String file) {
        if (scope != null) {
            // Use the cursor snapshot, not the analyzer's live map: scopes restored
            // while Found unwinds (switch cases) must remain visible to the engine.
            var engine = new TypeEngine(project,unit,file,scope.owner(),scope.isStatic(),scope.locals());
            for (var type : scope.localClasses()) engine.local(type);
            if (scope.anonymousBody() != null)
                engine.injectAnonymous(scope.owner(),scope.anonymousParent(),scope.anonymousBody());
            return engine;
        }
        return new TypeEngine(project,unit,file,null,true,Collections.emptyMap());
    }
    static CompletionSite at(String text, int caret,Symbols project,String file,BlockCache previous) {
        if (caret <= 0 || caret > text.length()) return null;
        int start = caret, end = caret;
        while (start > 0 && Character.isJavaIdentifierPart(text.charAt(start-1))) start--;
        while (end < text.length() && Character.isJavaIdentifierPart(text.charAt(end))) end++;
        if (start < caret && !Character.isJavaIdentifierStart(text.charAt(start))) return null;
        String marker = "__jmini_cursor__";
        if (text.contains(marker)) marker += UUID.randomUUID().toString().replace("-","");
        String before = text.substring(0,start) + marker;
        List<Token> tokens;
        try { tokens = new Lexer(before + text.substring(end)).scanTokens(); }
        catch (Lexer.LexerException e) {
            try { tokens = new Lexer(before).scanTokens(); }
            catch (Lexer.LexerException incompleteLiteral) { return null; }
        }
        int hole = 0;
        while (hole < tokens.size() && !tokens.get(hole).getLexeme().equals(marker)) hole++;
        if (hole == tokens.size()) return null; // comment, character or string
        Token cursor = tokens.get(hole);
        boolean reference = hole > 0 && tokens.get(hole-1).getType() == COLONCOLON;
        boolean member = reference || hole > 0 && tokens.get(hole-1).getType() == DOT;
        int from = hole;
        if (member) while (from >= 2 && (from == hole || tokens.get(from-1).getType() == DOT)
                && tokens.get(from-2).getType() == IDENTIFIER) from -= 2;
        StringBuilder name = new StringBuilder();
        for (int i=from; i<hole-1; i++) name.append(tokens.get(i).getLexeme());
        int header = 0;
        while (header < hole && (tokens.get(header).getType() == IMPORT || tokens.get(header).getType() == PACKAGE)) {
            int next = header;
            while (next < hole && tokens.get(next).getType() != SEMICOLON) next++;
            if (next == hole) break;
            header = next+1;
        }
        boolean importing = header < hole && tokens.get(header).getType() == IMPORT;
        int importAt = 0;
        if (header > 0) {
            Token last = tokens.get(header-1);
            for (int line=1; line<last.getLine(); line++) importAt = text.indexOf('\n',importAt)+1;
            importAt += last.getColumn();
            if (importAt > start || text.charAt(importAt-1) != ';') importAt = -1;
        }
        boolean annotation = hole > 0 && tokens.get(hole-1).getType() == AT;
        boolean catchType = catchPosition(tokens,hole);
        boolean throwsType = throwsPosition(tokens,hole);
        boolean implementsType = implementsPosition(tokens,hole);
        boolean type = annotation || catchType || throwsType || typePosition(tokens,hole);
        boolean caseLabel = !importing && insideCaseLabel(tokens,hole);
        String expected = expectedType(text,start);
        ParsedSource parsed = importing ? null : parse(tokens,previous);
        if (parsed == null && !importing) {
            for (var repair : repairs(tokens,hole)) {
                parsed = parse(repair,previous);
                if (parsed != null) break;
            }
            if (parsed == null) {
                var terminated = new ArrayList<>(tokens);
                terminated.add(hole+1,new Token(SEMICOLON,";",null,0,0));
                parsed = parse(terminated,previous);
            }
            if (parsed == null) parsed = closePrefix(tokens,hole);
        }
        CursorScope scope = parsed == null ? null : CursorScope.find(parsed,cursor,project,file);
        if (parsed == null) {
            var head = new ArrayList<>(tokens.subList(0,header));
            head.add(tokens.get(tokens.size()-1));
            parsed = parse(head,null);
        }
        if (parsed == null) return null;
        var call = scope == null ? null : scope.call();
        var creation = scope == null ? null : scope.creation();
        int argument = argumentIndex(tokens,hole);
        if (argument < 0 || !direct(call,creation,argument,cursor)) argument = -1;
        return new CompletionSite(text.substring(start,caret), start,end,importAt,
                importing,member,reference,annotation,type,catchType,throwsType,implementsType,caseLabel,name.toString(),expected,
                call,creation,argument,parsed.unit(),scope);
    }
    private static boolean direct(MethodInvocationExpression call, NewObjectExpression creation,
                                  int argument, Token cursor) {
        List<Expression> arguments = call != null ? call.getArguments()
                : creation != null ? creation.getArguments() : null;
        if (arguments == null || argument >= arguments.size()) return false;
        Expression expression = arguments.get(argument);
        if (expression instanceof cn.langlang.javanter.ast.expression.LambdaExpression
                || expression instanceof cn.langlang.javanter.ast.expression.MethodReferenceExpression)
            return false;
        while (expression instanceof ParenthesizedExpression paren) expression = paren.getExpression();
        // Only a bare identifier is the argument slot itself; a member access belongs
        // to the receiver expression and must not inherit the call's parameter type.
        return expression instanceof cn.langlang.javanter.ast.expression.IdentifierExpression
                && expression.getToken() == cursor;
    }
    private static int argumentIndex(List<Token> tokens,int hole) {
        int depth = 0, open = -1;
        for (int i=hole-1;i>=0;i--) {
            switch (tokens.get(i).getType()) {
                case RPAREN, RBRACE, RBRACKET -> depth++;
                case LPAREN -> { if (depth>0) depth--; else { open = i; i = -1; } }
                case LBRACE, LBRACKET -> { if (depth>0) depth--; else return -1; }
                default -> { }
            }
        }
        if (open < 0) return -1;
        int commas = 0, level = 0;
        for (int i=open+1;i<hole;i++) {
            switch (tokens.get(i).getType()) {
                case LPAREN, LBRACE, LBRACKET -> level++;
                case RPAREN, RBRACE, RBRACKET -> level--;
                case COMMA -> { if (level == 0) commas++; }
                default -> { }
            }
        }
        return commas;
    }
    private static boolean insideCaseLabel(List<Token> tokens,int hole) {
        for (int i=hole-1;i>=0 && i>hole-200;i--) {
            switch (tokens.get(i).getType()) {
                case CASE -> { return true; }
                case COLON, ARROW, LBRACE, RBRACE, SEMICOLON -> { return false; }
                default -> { }
            }
        }
        return false;
    }
    private static boolean typePosition(List<Token> tokens,int hole) {
        int i = hole-1;
        while (i>=0 && (tokens.get(i).getType()==IDENTIFIER || tokens.get(i).getType()==DOT)) i--;
        if (i>=0) {
            switch (tokens.get(i).getType()) {
                case NEW, EXTENDS, IMPLEMENTS, THROWS, INSTANCEOF -> { return true; }
                default -> { }
            }
        }
        for (int j=hole-1;j>=0 && j>hole-40;j--) {
            switch (tokens.get(j).getType()) {
                case IMPLEMENTS, EXTENDS, THROWS -> { return true; }
                case SEMICOLON, LBRACE, RBRACE, LPAREN, RPAREN, ASSIGN, ARROW -> { return false; }
                default -> { }
            }
        }
        return false;
    }
    private static boolean throwsPosition(List<Token> tokens,int hole) {
        for (int i=hole-1;i>=0 && i>hole-40;i--) {
            switch (tokens.get(i).getType()) {
                case THROWS -> { return true; }
                case LBRACE, RBRACE, SEMICOLON, ASSIGN, NEW, EXTENDS, IMPLEMENTS -> { return false; }
                default -> { }
            }
        }
        return false;
    }
    private static boolean implementsPosition(List<Token> tokens,int hole) {
        for (int i=hole-1;i>=0 && i>hole-40;i--) {
            switch (tokens.get(i).getType()) {
                case IMPLEMENTS -> { return true; }
                case EXTENDS, THROWS, LBRACE, RBRACE, SEMICOLON, LPAREN, ASSIGN -> { return false; }
                default -> { }
            }
        }
        return false;
    }
    private static boolean catchPosition(List<Token> tokens,int hole) {
        for (int i=hole-1;i>=0 && i>hole-40;i--) {
            switch (tokens.get(i).getType()) {
                case CATCH -> { return true; }
                case LBRACE, RBRACE, SEMICOLON, ASSIGN, RPAREN -> { return false; }
                default -> { }
            }
        }
        return false;
    }
    private static String expectedType(String text,int start) {
        int assign = text.lastIndexOf('=',start-1);
        if (assign < 0 || !text.substring(assign+1,start).trim().isEmpty()) return null;
        // `==`, `!=`, `<=` and `>=` are comparisons, not declarations.
        if (assign > 0 && "=!<>".indexOf(text.charAt(assign-1)) >= 0) return null;
        if (assign+1 < text.length() && text.charAt(assign+1) == '=') return null;
        int from = assign;
        while (from > 0) {
            char c = text.charAt(from-1);
            if (c==';'||c=='{'||c=='}'||c=='('||c==')'||c=='='||c==','||c=='\n') break;
            from--;
        }
        var declaration = text.substring(from,assign).trim();
        if (declaration.isEmpty()) return null;
        int split = -1, depth = 0;
        for (int i=declaration.length()-1;i>=0;i--) {
            char c = declaration.charAt(i);
            if (c=='>'||c==']') depth++;
            else if (c=='<'||c=='[') depth--;
            else if (Character.isWhitespace(c) && depth==0) { split = i; break; }
        }
        if (split < 0) return null;
        var type = declaration.substring(0,split).trim();
        int generic = type.indexOf('<');
        if (generic >= 0) type = type.substring(0,generic);
        int array = type.indexOf('[');
        if (array >= 0) type = type.substring(0,array);
        type = type.trim();
        return type.isEmpty() || type.equals("var") ? null : type;
    }
    private static List<List<Token>> repairs(List<Token> tokens,int hole) {
        var repairs = new ArrayList<List<Token>>();
        int i = hole-1;
        while (i>=0 && (tokens.get(i).getType()==IDENTIFIER || tokens.get(i).getType()==DOT)) i--;
        if (i>=0 && tokens.get(i).getType()==NEW) {
            var copy = new ArrayList<>(tokens);
            copy.add(hole+1,new Token(LPAREN,"(",null,0,0));
            copy.add(hole+2,new Token(RPAREN,")",null,0,0));
            repairs.add(copy);
        }
        if (catchPosition(tokens,hole)) {
            var copy = new ArrayList<>(tokens);
            copy.add(hole+1,new Token(IDENTIFIER,"e",null,0,0));
            repairs.add(copy);
        }
        if (insideCaseLabel(tokens,hole)) {
            var colon = new ArrayList<>(tokens);
            colon.add(hole+1,new Token(COLON,":",null,0,0));
            repairs.add(colon);
            var arrow = new ArrayList<>(tokens);
            arrow.add(hole+1,new Token(ARROW,"->",null,0,0));
            arrow.add(hole+2,new Token(LBRACE,"{",null,0,0));
            arrow.add(hole+3,new Token(RBRACE,"}",null,0,0));
            repairs.add(arrow);
        }
        return repairs;
    }

    private static ParsedSource parse(List<Token> tokens, BlockCache previous) {
        try { return new Parser(new ArrayList<>(tokens)).parseSource(previous,new BlockCache(tokens)); }
        catch (Parser.ParseError | IndexOutOfBoundsException e) { return null; }
    }

    private static ParsedSource closePrefix(List<Token> tokens, int hole) {
        var open = new ArrayDeque<TokenType>();
        var prefix = new ArrayList<>(tokens.subList(0,hole+1));
        for (Token token : prefix) switch (token.getType()) {
            case LPAREN -> open.push(RPAREN);
            case LBRACE -> open.push(RBRACE);
            case LBRACKET -> open.push(RBRACKET);
            case RPAREN, RBRACE, RBRACKET -> { if (!open.isEmpty()) open.pop(); }
            default -> { }
        }
        while (!open.isEmpty() && open.peek() != RBRACE) {
            var type = open.pop();
            prefix.add(new Token(type,type == RPAREN ? ")" : "]",null,0,0));
        }
        prefix.add(new Token(SEMICOLON,";",null,0,0));
        for (var type : open) prefix.add(new Token(type,"}",null,0,0));
        prefix.add(tokens.get(tokens.size()-1));
        // Ignore a broken preceding statement without relaxing real lint or execution.
        try { return new Parser(new ArrayList<>(prefix)).parseSource(); }
        catch (Parser.ParseError error) {
            int bad = prefix.indexOf(error.getToken());
            if (bad < 0 || bad >= hole) return null;
            int first = bad, last = bad;
            while (first > 0 && !boundary(prefix.get(first-1))) first--;
            while (last < hole && !boundary(prefix.get(last))) last++;
            if (last >= hole || prefix.get(last).getType() != SEMICOLON) return null;
            prefix.subList(first,last+1).clear();
            return parse(prefix,null);
        } catch (IndexOutOfBoundsException e) { return null; }
    }

    private static boolean boundary(Token token) {
        return token.getType() == SEMICOLON || token.getType() == LBRACE || token.getType() == RBRACE;
    }
}
