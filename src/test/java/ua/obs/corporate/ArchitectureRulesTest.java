package ua.obs.corporate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Source-level layering rules: inner layers never see outer ones, the domain is plain Java and REST controllers only bind HTTP to use cases. */
class ArchitectureRulesTest {
    private static final Path MAIN = Path.of("src/main/java/ua/obs/corporate");
    private static final Pattern REFERENCE = Pattern.compile("ua\\.obs\\.corporate\\.[a-z]+(\\.[A-Za-z]+)*");
    private static final Pattern LOCAL_VAR = Pattern.compile("\\bvar\\s+[A-Za-z_$][\\w$]*\\s*[=:,)]");
    private static final Pattern CONTROL_FLOW = Pattern.compile("\\b(if|else|for|while|switch|case|throw|try|catch|new|enum)\\b");

    @Test
    void domainDependsOnNoOtherLayer() throws IOException {
        assertThat(references(MAIN.resolve("domain"), "ua.obs.corporate.application", "ua.obs.corporate.infrastructure",
                "ua.obs.corporate.web", "ua.obs.corporate.grpc", "ua.obs.corporate.messaging", "ua.obs.corporate.audit")).isEmpty();
    }

    @Test
    void domainUsesNoFramework() throws IOException {
        assertThat(references(MAIN.resolve("domain"), "org.springframework", "jakarta", "javax", "org.hibernate",
                "tools.jackson", "com.fasterxml", "com.google", "io.grpc")).isEmpty();
    }

    @Test
    void applicationDependsOnlyOnDomainAndItsOwnPorts() throws IOException {
        assertThat(references(MAIN.resolve("application"), "ua.obs.corporate.infrastructure", "ua.obs.corporate.web",
                "ua.obs.corporate.grpc", "ua.obs.corporate.messaging", "ua.obs.corporate.audit")).isEmpty();
    }

    @Test
    void applicationDoesNotChooseTransportSerializationOrEncryption() throws IOException {
        assertThat(references(MAIN.resolve("application"), "tools.jackson", "com.fasterxml", "com.google.protobuf",
                "io.grpc", "jakarta.persistence", "javax.crypto")).isEmpty();
    }

    @Test
    void inboundAdaptersDependOnUseCaseContracts() throws IOException {
        for (String adapter : List.of("web", "grpc", "messaging"))
            assertThat(references(MAIN.resolve(adapter), "ua.obs.corporate.application.service")).isEmpty();
    }

    @Test
    void useCasesDoNotDependOnConcreteCollaboratingServices() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path service : sources(MAIN.resolve("application/service"))) {
            Matcher reference = REFERENCE.matcher(code(service));
            while (reference.find())
                if (reference.group().startsWith("ua.obs.corporate.application.service."))
                    violations.add(service.getFileName() + " -> " + reference.group());
        }
        assertThat(violations).isEmpty();
    }

    @Test
    void registryQueriesCannotWriteOrAcquireMutationLocks() throws IOException {
        String queries = code(MAIN.resolve("application/service/RegistryQueries.java"));
        assertThat(queries).doesNotContain("ClientWriter", "ClientLocking", "ClientLogoWriter", "ClientMutations",
                "MutationReceipts", "ClientJournal");
    }

    @Test
    void auditExtensionDoesNotEnumerateConcreteUseCases() throws IOException {
        assertThat(references(MAIN.resolve("audit"), "ua.obs.corporate.application.service")).isEmpty();
    }

    @Test
    void adaptersShareOnlyTheProtobufWireContract() throws IOException {
        assertThat(references(MAIN.resolve("grpc"), "ua.obs.corporate.messaging", "ua.obs.corporate.web")).isEmpty();
        assertThat(references(MAIN.resolve("messaging"), "ua.obs.corporate.grpc", "ua.obs.corporate.web")).isEmpty();
        assertThat(references(MAIN.resolve("web"), "ua.obs.corporate.grpc", "ua.obs.corporate.messaging", "ua.obs.corporate.wire")).isEmpty();
        assertThat(references(MAIN.resolve("wire"), "ua.obs.corporate.grpc", "ua.obs.corporate.messaging", "ua.obs.corporate.web")).isEmpty();
    }

    @Test
    void restContractDoesNotExposeTheDomainModel() throws IOException {
        assertThat(references(MAIN.resolve("web/request"), "ua.obs.corporate.domain")).isEmpty();
        assertThat(references(MAIN.resolve("web/response"), "ua.obs.corporate.domain")).isEmpty();
    }

    @Test
    void restControllersOnlyBindHttpToApplicationServices() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path controller : sources(MAIN.resolve("web"))) {
            if (!controller.getFileName().toString().endsWith("Controller.java")) continue;
            String code = code(controller);
            Matcher reference = REFERENCE.matcher(code);
            while (reference.find()) {
                String name = reference.group();
                if (!name.startsWith("ua.obs.corporate.web") && !name.startsWith("ua.obs.corporate.application.port.")
                        && !name.equals("ua.obs.corporate.application.access.AccessIdentity")) violations.add(controller.getFileName() + ": " + name);
            }
            Matcher logic = CONTROL_FLOW.matcher(code);
            while (logic.find()) violations.add(controller.getFileName() + ": " + logic.group());
        }
        assertThat(violations).isEmpty();
    }

    @Test
    void localVariableTypesAreExplicit() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path source : sources(Path.of("src"))) {
            String[] lines = code(source).split("\n", -1);
            for (int i = 0; i < lines.length; i++)
                if (LOCAL_VAR.matcher(lines[i]).find()) violations.add(source + ":" + (i + 1));
        }
        assertThat(violations).isEmpty();
    }

    private static List<String> references(Path layer, String... forbidden) throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path source : sources(layer)) {
            String code = code(source);
            for (String prefix : forbidden) if (code.contains(prefix + ".")) violations.add(source.getFileName() + " -> " + prefix);
        }
        return violations;
    }

    private static List<Path> sources(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.filter(path -> path.toString().endsWith(".java")).sorted().toList();
        }
    }

    /** Source without comments and string literals, so prose cannot satisfy or break a rule. */
    private static String code(Path source) throws IOException {
        return Files.readString(source)
                .replaceAll("\"(?:\\\\.|[^\"\\\\\n])*\"", "\"\"")
                .replaceAll("(?s)/\\*.*?\\*/", "")
                .replaceAll("//[^\n]*", "");
    }
}
