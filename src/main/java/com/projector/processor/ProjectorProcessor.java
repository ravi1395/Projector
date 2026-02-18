package com.projector.processor;

import com.projector.Expose;
import com.projector.HttpMethod;
import com.projector.Projector;

import javax.annotation.processing.*;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.*;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Compile-time annotation processor that reads {@link Projector} and
 * {@link Expose} annotations from interfaces and generates Spring
 * {@code @RestController} source files.
 *
 * <p>Generated controllers:</p>
 * <ul>
 *   <li>Are placed in the same package as the annotated interface</li>
 *   <li>Are annotated with {@code @RestController} and {@code @RequestMapping}</li>
 *   <li>Implement the annotated interface</li>
 *   <li>Delegate to an auto-wired instance of the interface (the user
 *       provides the implementation as a Spring bean)</li>
 * </ul>
 */
@SupportedAnnotationTypes("com.projector.Projector")
@SupportedSourceVersion(SourceVersion.RELEASE_17)
public class ProjectorProcessor extends AbstractProcessor {

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        for (Element element : roundEnv.getElementsAnnotatedWith(Projector.class)) {
            if (element.getKind() != ElementKind.INTERFACE) {
                processingEnv.getMessager().printMessage(
                        Diagnostic.Kind.ERROR,
                        "@Projector can only be applied to interfaces",
                        element
                );
                continue;
            }
            TypeElement iface = (TypeElement) element;
            try {
                generateController(iface);
            } catch (IOException e) {
                processingEnv.getMessager().printMessage(
                        Diagnostic.Kind.ERROR,
                        "Failed to generate controller: " + e.getMessage(),
                        iface
                );
            }
        }
        return true;
    }

    // ---------------------------------------------------------------
    //  Code Generation
    // ---------------------------------------------------------------

    private void generateController(TypeElement iface) throws IOException {
        Projector projector = iface.getAnnotation(Projector.class);

        String packageName = getPackageName(iface);
        String interfaceName = iface.getSimpleName().toString();
        String controllerName = interfaceName + "Controller";
        String qualifiedName = packageName.isEmpty()
                ? controllerName
                : packageName + "." + controllerName;

        // Derive root path
        String rootPath = projector.value();
        if (rootPath == null || rootPath.isEmpty()) {
            // Default: lowercase interface name  (e.g. UserApi -> /userapi)
            rootPath = "/" + interfaceName.toLowerCase();
        }
        if (!rootPath.startsWith("/")) {
            rootPath = "/" + rootPath;
        }

        // Collect @Expose methods
        List<ExecutableElement> exposedMethods = new ArrayList<>();
        for (Element enclosed : iface.getEnclosedElements()) {
            if (enclosed.getKind() == ElementKind.METHOD
                    && enclosed.getAnnotation(Expose.class) != null) {
                exposedMethods.add((ExecutableElement) enclosed);
            }
        }

        if (exposedMethods.isEmpty()) {
            processingEnv.getMessager().printMessage(
                    Diagnostic.Kind.WARNING,
                    "@Projector interface " + interfaceName
                            + " has no @Expose methods — skipping controller generation",
                    iface
            );
            return;
        }

        // Collect all imports needed
        Set<String> imports = new LinkedHashSet<>();
        imports.add("org.springframework.web.bind.annotation.RestController");
        imports.add("org.springframework.web.bind.annotation.RequestMapping");
        imports.add("org.springframework.beans.factory.annotation.Autowired");

        // Determine per-method imports and build method descriptors
        List<MethodDescriptor> descriptors = new ArrayList<>();
        for (ExecutableElement method : exposedMethods) {
            MethodDescriptor md = buildDescriptor(method, imports);
            descriptors.add(md);
        }

        // Write source file
        JavaFileObject sourceFile = processingEnv.getFiler().createSourceFile(qualifiedName, iface);
        try (PrintWriter out = new PrintWriter(sourceFile.openWriter())) {
            // Package
            if (!packageName.isEmpty()) {
                out.println("package " + packageName + ";");
                out.println();
            }

            // Imports
            for (String imp : imports) {
                out.println("import " + imp + ";");
            }
            out.println();

            // Class declaration
            out.println("@RestController");
            out.println("@RequestMapping(\"" + rootPath + "\")");
            out.println("public class " + controllerName + " implements " + iface.getQualifiedName() + " {");
            out.println();

            // Delegate field
            out.println("    @Autowired");
            out.println("    private " + iface.getQualifiedName() + " delegate;");
            out.println();

            // Methods
            for (MethodDescriptor md : descriptors) {
                writeMethod(out, md);
            }

            out.println("}");
        }

        processingEnv.getMessager().printMessage(
                Diagnostic.Kind.NOTE,
                "Projector: generated " + qualifiedName
        );
    }

    // ---------------------------------------------------------------
    //  Helpers
    // ---------------------------------------------------------------

    private String getPackageName(TypeElement type) {
        return processingEnv.getElementUtils().getPackageOf(type)
                .getQualifiedName().toString();
    }

    /**
     * Resolves the Spring mapping annotation for the given HTTP method.
     */
    private String mappingAnnotation(HttpMethod method) {
        return switch (method) {
            case GET -> "GetMapping";
            case POST -> "PostMapping";
            case PUT -> "PutMapping";
            case DELETE -> "DeleteMapping";
            case PATCH -> "PatchMapping";
        };
    }

    private String mappingImport(HttpMethod method) {
        return "org.springframework.web.bind.annotation." + mappingAnnotation(method);
    }

    // ---------------------------------------------------------------
    //  MethodDescriptor builder
    // ---------------------------------------------------------------

    private MethodDescriptor buildDescriptor(ExecutableElement method, Set<String> imports) {
        Expose expose = method.getAnnotation(Expose.class);
        HttpMethod httpMethod = expose.method();
        String endpoint = expose.endpoint();
        if (endpoint == null || endpoint.isEmpty()) {
            endpoint = "/" + method.getSimpleName().toString();
        }
        if (!endpoint.startsWith("/")) {
            endpoint = "/" + endpoint;
        }

        imports.add(mappingImport(httpMethod));

        String returnType = method.getReturnType().toString();

        // Parameters
        List<ParamDescriptor> params = new ArrayList<>();
        boolean hasBody = httpMethod == HttpMethod.POST
                || httpMethod == HttpMethod.PUT
                || httpMethod == HttpMethod.PATCH;

        List<? extends VariableElement> parameters = method.getParameters();
        for (int i = 0; i < parameters.size(); i++) {
            VariableElement param = parameters.get(i);
            String paramType = param.asType().toString();
            String paramName = param.getSimpleName().toString();

            // Heuristic: for body-carrying methods, the first complex-type
            // parameter is annotated @RequestBody; otherwise @RequestParam.
            boolean isBody = false;
            if (hasBody && i == 0 && !isPrimitive(param.asType())) {
                isBody = true;
                imports.add("org.springframework.web.bind.annotation.RequestBody");
            } else {
                imports.add("org.springframework.web.bind.annotation.RequestParam");
            }

            params.add(new ParamDescriptor(paramType, paramName, isBody));
        }

        // If return type uses types from other packages, the interface's
        // own imports should cover them – generated class implements iface.

        return new MethodDescriptor(
                method.getSimpleName().toString(),
                returnType,
                httpMethod,
                endpoint,
                params,
                method.getReturnType().getKind() == TypeKind.VOID
        );
    }

    private boolean isPrimitive(TypeMirror type) {
        return type.getKind().isPrimitive()
                || type.toString().equals("java.lang.String");
    }

    // ---------------------------------------------------------------
    //  Method writer
    // ---------------------------------------------------------------

    private void writeMethod(PrintWriter out, MethodDescriptor md) {
        String annotation = mappingAnnotation(md.httpMethod);

        out.println("    @Override");
        out.println("    @" + annotation + "(\"" + md.endpoint + "\")");

        // Signature
        StringBuilder sig = new StringBuilder();
        sig.append("    public ").append(md.returnType).append(" ")
                .append(md.name).append("(");
        StringJoiner paramJoiner = new StringJoiner(", ");
        for (ParamDescriptor p : md.params) {
            String prefix = p.isBody ? "@RequestBody " : "@RequestParam ";
            paramJoiner.add(prefix + p.type + " " + p.name);
        }
        sig.append(paramJoiner).append(") {");
        out.println(sig);

        //  Body — delegate call
        StringBuilder delegateCall = new StringBuilder();
        delegateCall.append("delegate.").append(md.name).append("(");
        StringJoiner argJoiner = new StringJoiner(", ");
        for (ParamDescriptor p : md.params) {
            argJoiner.add(p.name);
        }
        delegateCall.append(argJoiner).append(")");

        if (md.returnsVoid) {
            out.println("        " + delegateCall + ";");
        } else {
            out.println("        return " + delegateCall + ";");
        }

        out.println("    }");
        out.println();
    }

    // ---------------------------------------------------------------
    //  Inner DTOs
    // ---------------------------------------------------------------

    private record MethodDescriptor(
            String name,
            String returnType,
            HttpMethod httpMethod,
            String endpoint,
            List<ParamDescriptor> params,
            boolean returnsVoid
    ) {}

    private record ParamDescriptor(
            String type,
            String name,
            boolean isBody
    ) {}
}
