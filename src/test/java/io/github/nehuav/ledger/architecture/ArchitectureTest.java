package io.github.nehuav.ledger.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.nehuav.ledger.LedgerApplication;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ArchitectureTest {

    private static final String BASE = "io.github.nehuav.ledger.";
    private static final Pattern DESCRIPTOR_CLASS = Pattern.compile("L([a-zA-Z0-9_/$]+);");

    @Test
    void packageDependencyRulesHold() throws Exception {
        Path classesRoot = Paths.get(LedgerApplication.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());

        List<String> violations = new ArrayList<>();
        int scanned = 0;

        try (Stream<Path> walk = Files.walk(classesRoot)) {
            List<Path> classFiles =
                    walk.filter(p -> p.toString().endsWith(".class")).toList();
            for (Path file : classFiles) {
                ClassModel model = ClassFile.of().parse(file);
                String owner = model.thisClass().asInternalName().replace('/', '.');
                if (!owner.startsWith(BASE) || owner.endsWith(".package-info")) {
                    continue;
                }
                scanned++;
                for (String target : referencedClasses(model)) {
                    if (target.equals(owner) || target.startsWith("[")) {
                        continue;
                    }
                    checkRule(owner, target, violations);
                }
            }
        }

        assertThat(scanned).as("scanned compiled production classes").isGreaterThanOrEqualTo(20);
        assertThat(violations).as("layer dependency violations").isEmpty();
    }

    private static void checkRule(String owner, String target, List<String> violations) {
        if (owner.startsWith(BASE + "domain.")) {
            if (!target.startsWith("java.") && !target.startsWith(BASE + "domain.")) {
                violations.add(owner + " -> " + target + " (domain must only depend on java.* and domain.*)");
            }
        } else if (owner.startsWith(BASE + "persistence.")) {
            if (target.startsWith(BASE + "application.") || target.startsWith(BASE + "api.")) {
                violations.add(owner + " -> " + target + " (persistence must not depend on application or api)");
            }
        } else if (owner.startsWith(BASE + "application.")) {
            if (target.startsWith(BASE + "api.")) {
                violations.add(owner + " -> " + target + " (application must not depend on api)");
            }
        } else if (owner.startsWith(BASE + "api.")) {
            if (target.startsWith(BASE + "persistence.")) {
                violations.add(owner + " -> " + target + " (api must not depend on persistence)");
            }
        }
    }

    private static Set<String> referencedClasses(ClassModel model) throws IOException {
        Set<String> refs = new HashSet<>();
        for (PoolEntry entry : model.constantPool()) {
            if (entry instanceof ClassEntry ce) {
                String name = ce.asInternalName();
                if (!name.startsWith("[")) {
                    refs.add(name.replace('/', '.'));
                }
            } else if (entry instanceof Utf8Entry utf8) {
                String s = utf8.stringValue();
                if (s.indexOf('L') >= 0 && s.indexOf(';') > s.indexOf('L')) {
                    Matcher m = DESCRIPTOR_CLASS.matcher(s);
                    while (m.find()) {
                        refs.add(m.group(1).replace('/', '.'));
                    }
                }
            }
        }
        return refs;
    }
}
