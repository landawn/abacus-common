package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;

final class UtilCycle2CompilationSupport {
    private UtilCycle2CompilationSupport() {
    }

    static void compile(final Path directory, final String name, final String body, final boolean expected) throws Exception {
        compileAll(directory, name, List.of(body), expected);
    }

    static void compileAll(final Path directory, final String prefix, final List<String> bodies, final boolean expected) throws Exception {
        Files.createDirectories(directory);
        final List<Path> sources = new ArrayList<>(bodies.size());
        for (final String body : bodies) {
            final String name = prefix + sources.size();
            final Path source = directory.resolve(name + ".java").toAbsolutePath();
            Files.writeString(source, "package com.landawn.abacus.util;\nimport java.util.*;\nclass " + name + " { void check() {\n" + body + "} }\n",
                    StandardCharsets.UTF_8);
            sources.add(source);
        }

        final var compiler = ToolProvider.getSystemJavaCompiler();
        final var diagnostics = new DiagnosticCollector<JavaFileObject>();
        final String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        final List<String> options = List.of("-proc:none", "-classpath", classpath, "-d", directory.toString());
        try (var files = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            final boolean success = compiler.getTask(null, files, diagnostics, options, null, files.getJavaFileObjectsFromPaths(sources)).call();
            assertEquals(expected, success, () -> diagnostics.getDiagnostics().toString());
        }

        if (!expected) {
            // A failed batch must have a type error for every invalid assignment.
            // Diagnostic codes stay stable across localized compiler messages.
            final Set<Path> rejected = new HashSet<>();
            for (final var problem : diagnostics.getDiagnostics()) {
                if (problem.getKind() == Diagnostic.Kind.ERROR) {
                    assertTrue("compiler.err.prob.found.req".equals(problem.getCode()) || "compiler.err.cant.apply.symbol".equals(problem.getCode()),
                            problem::toString);
                    rejected.add(Path.of(problem.getSource().toUri()));
                }
            }
            assertEquals(new HashSet<>(sources), rejected, () -> diagnostics.getDiagnostics().toString());
        }
    }
}
