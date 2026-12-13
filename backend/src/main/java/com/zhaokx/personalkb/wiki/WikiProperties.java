package com.zhaokx.personalkb.wiki;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.wiki")
public record WikiProperties(boolean enabled, boolean autoCompileEnabled, boolean chatEnabled) {
}
