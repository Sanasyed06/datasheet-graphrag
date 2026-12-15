package com.example.graphrag;

import java.util.Map;

import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

import com.example.graphrag.cli.CliRunner;

/**
 * Runs as a REST server by default, or as a one-shot CLI when the first argument is a command
 * ({@code index}, {@code query}, {@code stats}).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class GraphRagApplication {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(GraphRagApplication.class);
        boolean cli = args.length > 0 && CliRunner.COMMANDS.contains(args[0]);
        if (cli) {
            app.setWebApplicationType(WebApplicationType.NONE);
            app.setBannerMode(Banner.Mode.OFF);
            app.setDefaultProperties(Map.of(
                    "graphrag.cli.enabled", "true",
                    "logging.level.root", "WARN",
                    "logging.level.com.example.graphrag", "INFO",
                    "logging.level.com.example.graphrag.GraphRagApplication", "WARN",
                    "logging.pattern.console", "%d{HH:mm:ss} %msg%n"));
            System.exit(SpringApplication.exit(app.run(args)));
        }
        app.run(args);
    }
}