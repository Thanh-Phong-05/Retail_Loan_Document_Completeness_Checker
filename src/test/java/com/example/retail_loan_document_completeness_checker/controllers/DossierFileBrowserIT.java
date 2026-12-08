package com.example.retail_loan_document_completeness_checker.controllers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

/** Opt-in local browser bridge. Never part of the production application's component scan. */
@EnabledIfEnvironmentVariable(named="FILE87_PO_BROWSER", matches="true")
@Import(DossierFileBrowserIT.BrowserConfiguration.class)
class DossierFileBrowserIT extends DossierFileOwnershipTests {
    static volatile Map<String,Object> fixture = Map.of();

    @TestConfiguration(proxyBeanMethods=false)
    static class BrowserConfiguration {
        @Bean FixtureController fixtureController() { return new FixtureController(); }
    }
    @RestController
    static class FixtureController {
        @GetMapping("/api/v1/__file87_browser_fixture")
        Map<String,Object> session() { return fixture; }
    }

    @Test
    void liveViewerBridge() throws Exception {
        Path root=Path.of("frontend","tests","fixtures");
        BYTES[0]=Files.readAllBytes(root.resolve("fixture.pdf"));
        BYTES[1]=Files.readAllBytes(root.resolve("fixture.png"));
        BYTES[2]=Files.readAllBytes(root.resolve("fixture.jpeg"));
        String app=APP+"-browser";
        var uploaded=upload(app,"customer-A");
        assertThat(uploaded.statusCode()).isEqualTo(201);
        fixture=Map.of("password",PASSWORD,"applicationId",app,
                "documents",json.readTree(uploaded.body()).get("documents"));
        Path ready=Path.of("target","file87-browser-ready.json"), stop=Path.of("target","file87-browser-stop");
        Files.deleteIfExists(stop);
        Files.writeString(ready,"{\"port\":"+server.getWebServer().getPort()+"}");
        try {
            long deadline=System.nanoTime()+java.time.Duration.ofMinutes(8).toNanos();
            while(!Files.exists(stop) && System.nanoTime()<deadline) Thread.sleep(250);
            assertThat(Files.exists(stop)).as("Browser checks must explicitly finish").isTrue();
        } finally {
            fixture=Map.of();
            Files.deleteIfExists(ready);
            Files.deleteIfExists(stop);
        }
    }
}
