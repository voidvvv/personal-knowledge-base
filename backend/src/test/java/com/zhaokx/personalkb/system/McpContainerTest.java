package com.zhaokx.personalkb.system;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@EnabledIfSystemProperty(named = "pkb.mcp", matches = "true")
class McpContainerTest {
    @Test
    void runContractsInDisposableCluster() throws Exception {
        try (var db = new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg17"))) {
            db.start();
            assertThat(db.getHost()).isIn("localhost", "127.0.0.1");
            var builder = new ProcessBuilder("node", "node_modules/vitest/vitest.mjs", "run", "--maxWorkers=2")
                    .directory(new File("../mcp")).redirectErrorStream(true);
            builder.environment().put("KB_MCP_TEST_DB_URL", "postgres://" + db.getUsername() + ":" + db.getPassword()
                    + "@127.0.0.1:" + db.getMappedPort(5432) + "/postgres");
            builder.environment().put("NO_COLOR", "1");
            Process process = builder.start();
            try {
                var output = Thread.startVirtualThread(() -> process.inputReader().lines()
                        .filter(line -> line.matches(".*(Test Files|Tests  |FAIL |AssertionError|error: ).*"))
                        .filter(line -> !line.contains("://") && !line.contains(db.getPassword() + "@"))
                        .forEach(System.out::println));
                assertThat(process.waitFor(180, TimeUnit.SECONDS)).isTrue();
                output.join();
                assertThat(process.exitValue()).isZero();
            } finally {
                process.destroyForcibly();
            }
        }
    }
}
