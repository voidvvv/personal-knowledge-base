package com.zhaokx.personalkb;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * 应用入口。配置属性由 @ConfigurationPropertiesScan 绑定。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class PersonalKbApplication {

    private PersonalKbApplication() {
    }

    public static void main(String[] args) {
        SpringApplication.run(PersonalKbApplication.class, args);
    }
}
