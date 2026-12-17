package com.jagat.clippy;

import javafx.application.Platform;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Clippy Bhai - a cloud-powered hydration companion.
 * <p>
 * The JavaFX toolkit is started manually via {@link Platform#startup(Runnable)} instead of
 * {@code Application.launch}, so the app runs from a plain classpath (fat jar / spring-boot:run)
 * and Spring owns the lifecycle.
 */
@SpringBootApplication
@EnableScheduling
@ConfigurationPropertiesScan
public class ClippyApplication {

    public static void main(String[] args) {
        // Spring Boot forces headless=true by default; the SystemTray needs a real AWT toolkit.
        System.setProperty("java.awt.headless", "false");

        // Keep the FX toolkit alive while the companion window is hidden (tray-only mode).
        Platform.setImplicitExit(false);
        Platform.startup(() -> { });

        new SpringApplicationBuilder(ClippyApplication.class)
                .headless(false)
                .run(args);
    }
}
