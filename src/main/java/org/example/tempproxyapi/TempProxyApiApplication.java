package org.example.tempproxyapi;

import org.example.tempproxyapi.config.AppProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(AppProperties.class)
public class TempProxyApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(TempProxyApiApplication.class, args);
    }

}
