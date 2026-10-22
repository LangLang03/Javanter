package cn.langlang.javanter.interpreter;

import java.io.File;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Discovers class names inside a package on the JVM classpath or on Android.
 *
 * <p>This used to live inside {@link Interpreter}, mixing class-file/DEX/JAR scanning
 * with execution orchestration. It has no interpreter state and is now a pure
 * utility, which keeps {@link Interpreter} focused on running code.</p>
 */
public final class ClassPathScanner {
    private static final Logger LOGGER = Logger.getLogger(ClassPathScanner.class.getName());

    private ClassPathScanner() {}

    /** Entry point: finds top-level class names in the given package. */
    public static Set<String> findClasses(String packageName) {
        if (isAndroidRuntime()) {
            return findClassesOnAndroid(packageName);
        }
        return findClassesOnJVM(packageName);
    }

    private static boolean isAndroidRuntime() {
        try {
            Class.forName("android.os.Build");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
    
    private static Set<String> findClassesOnAndroid(String packageName) {
        Set<String> classNames = new HashSet<>();
        
        try {
            ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
            if (classLoader == null) {
                classLoader = ClassLoader.getSystemClassLoader();
            }
            
            try {
                Class<?> dexFileClass = Class.forName("dalvik.system.DexFile");
                java.lang.reflect.Method getSourceMethod = null;
                
                Class<?> pathClassLoaderClass = Class.forName("dalvik.system.PathClassLoader");
                if (pathClassLoaderClass.isInstance(classLoader)) {
                    getSourceMethod = pathClassLoaderClass.getDeclaredMethod("getPath");
                    getSourceMethod.setAccessible(true);
                    Object path = getSourceMethod.invoke(classLoader);
                    if (path instanceof String) {
                        String[] dexPaths = ((String) path).split(java.io.File.pathSeparator);
                        for (String dexPath : dexPaths) {
                            classNames.addAll(scanDexFile(dexPath, packageName, dexFileClass));
                        }
                    }
                }
                
                Class<?> dexClassLoaderClass = Class.forName("dalvik.system.DexClassLoader");
                if (dexClassLoaderClass.isInstance(classLoader)) {
                    java.lang.reflect.Field pathListField = findField(classLoader.getClass(), "pathList");
                    if (pathListField != null) {
                        pathListField.setAccessible(true);
                        Object pathList = pathListField.get(classLoader);
                        if (pathList != null) {
                            java.lang.reflect.Field dexElementsField = findField(pathList.getClass(), "dexElements");
                            if (dexElementsField != null) {
                                dexElementsField.setAccessible(true);
                                Object[] dexElements = (Object[]) dexElementsField.get(pathList);
                                for (Object element : dexElements) {
                                    java.lang.reflect.Field dexFileField = findField(element.getClass(), "dexFile");
                                    if (dexFileField != null) {
                                        dexFileField.setAccessible(true);
                                        Object dexFile = dexFileField.get(element);
                                        if (dexFile != null) {
                                            classNames.addAll(extractClassesFromDexFile(dexFile, packageName));
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Exception e) {
                LOGGER.log(Level.FINE, "Error scanning DexClassLoader on Android for package: " + packageName, e);
            }
            
            String path = packageName.replace('.', '/');
            Enumeration<java.net.URL> resources = classLoader.getResources(path);
            while (resources.hasMoreElements()) {
                java.net.URL resource = resources.nextElement();
                classNames.addAll(findClassesInDirectory(new java.io.File(resource.getFile()), packageName));
            }
            
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Error finding classes on Android for package: " + packageName, e);
        }
        
        return classNames;
    }
    
    private static Set<String> scanDexFile(String dexPath, String packageName, Class<?> dexFileClass) {
        Set<String> classNames = new HashSet<>();
        try {
            java.lang.reflect.Constructor<?> constructor = dexFileClass.getConstructor(String.class);
            Object dexFile = constructor.newInstance(dexPath);
            java.lang.reflect.Method entriesMethod = dexFileClass.getMethod("entries");
            @SuppressWarnings("unchecked")
            Enumeration<String> entries = (Enumeration<String>) entriesMethod.invoke(dexFile);
            
            String prefix = packageName + ".";
            while (entries.hasMoreElements()) {
                String className = entries.nextElement();
                if (className.startsWith(prefix)) {
                    String simpleName = className.substring(prefix.length());
                    if (!simpleName.contains(".") && !simpleName.contains("$")) {
                        if (isValidClassName(simpleName)) {
                            classNames.add(simpleName);
                        }
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.log(Level.FINE, "Error scanning dex file: " + dexPath + " for package: " + packageName, e);
        }
        return classNames;
    }
    
    private static Set<String> extractClassesFromDexFile(Object dexFile, String packageName) {
        Set<String> classNames = new HashSet<>();
        try {
            java.lang.reflect.Method entriesMethod = dexFile.getClass().getMethod("entries");
            @SuppressWarnings("unchecked")
            Enumeration<String> entries = (Enumeration<String>) entriesMethod.invoke(dexFile);
            
            String prefix = packageName + ".";
            while (entries.hasMoreElements()) {
                String className = entries.nextElement();
                if (className.startsWith(prefix)) {
                    String simpleName = className.substring(prefix.length());
                    if (!simpleName.contains(".") && !simpleName.contains("$")) {
                        if (isValidClassName(simpleName)) {
                            classNames.add(simpleName);
                        }
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.log(Level.FINE, "Error extracting classes from dex file for package: " + packageName, e);
        }
        return classNames;
    }
    
    private static java.lang.reflect.Field findField(Class<?> clazz, String name) {
        while (clazz != null) {
            try {
                return clazz.getDeclaredField(name);
            } catch (NoSuchFieldException e) {
                clazz = clazz.getSuperclass();
            }
        }
        return null;
    }
    
    private static Set<String> findClassesOnJVM(String packageName) {
        Set<String> classNames = new HashSet<>();
        String path = packageName.replace('.', '/');
        
        try {
            ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
            if (classLoader == null) {
                classLoader = ClassLoader.getSystemClassLoader();
            }
            
            Enumeration<java.net.URL> resources = classLoader.getResources(path);
            
            while (resources.hasMoreElements()) {
                java.net.URL resource = resources.nextElement();
                if (resource.getProtocol().equals("file")) {
                    classNames.addAll(findClassesInDirectory(new java.io.File(resource.getFile()), packageName));
                } else if (resource.getProtocol().equals("jar")) {
                    classNames.addAll(findClassesInJar(resource, path));
                }
            }
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Error finding classes on JVM for package: " + packageName, e);
        }
        
        return classNames;
    }
    
    private static Set<String> findClassesInDirectory(java.io.File directory, String packageName) {
        Set<String> classNames = new HashSet<>();
        if (!directory.exists()) {
            return classNames;
        }
        
        try {
            String canonicalPath = directory.getCanonicalPath();
            String absolutePath = directory.getAbsolutePath();
            if (!canonicalPath.equals(absolutePath) && !canonicalPath.equals(new java.io.File(absolutePath).getCanonicalPath())) {
                LOGGER.log(Level.WARNING, "Potential path traversal detected for directory: " + absolutePath);
                return classNames;
            }
        } catch (java.io.IOException e) {
            LOGGER.log(Level.WARNING, "Failed to validate directory path: " + directory.getPath(), e);
            return classNames;
        }
        
        java.io.File[] files = directory.listFiles();
        if (files == null) {
            return classNames;
        }
        
        for (java.io.File file : files) {
            if (file.isDirectory()) {
                continue;
            }
            
            String name = file.getName();
            if (name.endsWith(".class")) {
                String className = name.substring(0, name.length() - 6);
                if (isValidClassName(className)) {
                    classNames.add(className);
                }
            }
        }
        
        return classNames;
    }

    /**
     * Scans a JAR file to find classes in a specific package.
     *
     * <p>This method:</p>
     * <ol>
     *   <li>Extracts the JAR file path from the URL (handling {@code jar:file://} protocol)</li>
     *   <li>Validates the path to prevent path traversal attacks</li>
     *   <li>Opens the JAR and iterates through entries</li>
     *   <li>Filters class files belonging to the target package</li>
     * </ol>
     *
     * <p>Security measures:</p>
     * <ul>
     *   <li>URL decodes the file path</li>
     *   <li>Canonical path validation ensures the JAR is at an expected location</li>
     *   <li>Entry names with {@code ".."} are skipped</li>
     *   <li>Only top-level classes (not inner classes) are included</li>
     * </ul>
     *
     * @param jarUrl The URL pointing to the JAR file
     * @param packagePath The package path to filter (e.g., "java/util")
     * @return Set of simple class names found in the package
     */
    private static Set<String> findClassesInJar(java.net.URL jarUrl, String packagePath) {
        Set<String> classNames = new HashSet<>();
        
        try {
            String jarPath = jarUrl.getPath();
            int bangIndex = jarPath.indexOf('!');
            if (bangIndex == -1) {
                return classNames;
            }
            
            String filePath = jarPath.substring(0, bangIndex);
            if (filePath.startsWith("file:")) {
                filePath = filePath.substring(5);
            }
            
            String decodedPath = java.net.URLDecoder.decode(filePath, "UTF-8");
            java.io.File jarFile = new java.io.File(decodedPath);
            
            try {
                String canonicalPath = jarFile.getCanonicalPath();
                String absolutePath = jarFile.getAbsolutePath();
                if (!canonicalPath.equals(absolutePath)) {
                    LOGGER.log(Level.WARNING, "Potential path traversal detected for jar file: " + absolutePath);
                    return classNames;
                }
            } catch (java.io.IOException e) {
                LOGGER.log(Level.WARNING, "Failed to validate jar file path: " + decodedPath, e);
                return classNames;
            }
            
            try (java.util.jar.JarFile jar = new java.util.jar.JarFile(jarFile)) {
                Enumeration<java.util.jar.JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    java.util.jar.JarEntry entry = entries.nextElement();
                    String entryName = entry.getName();
                    
                    if (entryName.contains("..")) {
                        continue;
                    }
                    
                    if (entryName.startsWith(packagePath + "/") && entryName.endsWith(".class")) {
                        String className = entryName.substring(packagePath.length() + 1, entryName.length() - 6);
                        if (!className.contains("/") && !className.contains("$")) {
                            if (isValidClassName(className)) {
                                classNames.add(className);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Error finding classes in jar: " + jarUrl.getPath(), e);
        }
        
        return classNames;
    }
    
    private static boolean isValidClassName(String name) {
        if (name.isEmpty()) {
            return false;
        }
        if (!Character.isJavaIdentifierStart(name.charAt(0))) {
            return false;
        }
        for (int i = 1; i < name.length(); i++) {
            if (!Character.isJavaIdentifierPart(name.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
