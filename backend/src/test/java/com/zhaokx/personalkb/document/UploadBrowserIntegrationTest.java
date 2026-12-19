package com.zhaokx.personalkb.document;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.TestcontainersConfiguration;
import java.io.File;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

@EnabledIfSystemProperty(named = "pkb.browser", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
        "app.revisions.dispatch-delay=3600000", "app.revisions.enabled=true",
        "server.address=127.0.0.1", "server.port=8087", "app.storage.type=local",
        "app.cors.allowed-origins=http://127.0.0.1:5179", "app.storage.local-dir=target/browser-uploads",
        "app.rate-limit.ingest-per-minute=100", "app.rate-limit.default-per-minute=600"
})
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
@ActiveProfiles("mock")
@Import(TestcontainersConfiguration.class)
class UploadBrowserIntegrationTest {
    @Test
    void desktopAndMobile() throws Exception {
        Process browser = new ProcessBuilder("node", "e2e/upload-isolated.mjs")
                .directory(new File("../frontend")).redirectErrorStream(true).start();
        Thread output = Thread.startVirtualThread(() -> browser.inputReader(java.nio.charset.StandardCharsets.UTF_8)
                .lines().forEach(System.out::println));
        try {
            assertThat(browser.waitFor(150, TimeUnit.SECONDS)).isTrue();
            output.join(5000);
            assertThat(browser.exitValue()).isZero();
        } finally {
            if (browser.isAlive()) {
                browser.descendants().forEach(ProcessHandle::destroy);
                browser.destroyForcibly();
            }
        }
    }
}
