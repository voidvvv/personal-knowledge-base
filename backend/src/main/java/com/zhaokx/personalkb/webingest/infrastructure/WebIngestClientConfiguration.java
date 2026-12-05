package com.zhaokx.personalkb.webingest.infrastructure;

import com.zhaokx.personalkb.common.config.WebIngestProperties;
import com.zhaokx.personalkb.webingest.domain.HostResolver;
import com.zhaokx.personalkb.webingest.domain.PageFetcher;
import com.zhaokx.personalkb.webingest.domain.PrivateAddressPolicy;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 8.2 的抓取客户端装配：校验型 DnsResolver + 关闭自动重定向 + 超时配置。
 */
@Configuration
public class WebIngestClientConfiguration {

    @Bean(destroyMethod = "close")
    public PageFetcher pageFetcher(HostResolver hostResolver, PrivateAddressPolicy addressPolicy,
            WebIngestProperties properties) {
        ValidatingDnsResolver dnsResolver = new ValidatingDnsResolver(hostResolver, addressPolicy);
        PoolingHttpClientConnectionManager connectionManager =
                PoolingHttpClientConnectionManagerBuilder.create()
                        .setDnsResolver(dnsResolver)
                        .setDefaultConnectionConfig(ConnectionConfig.custom()
                                .setConnectTimeout(Timeout.ofSeconds(properties.connectTimeoutSeconds()))
                                .build())
                        .build();
        RequestConfig requestConfig = RequestConfig.custom()
                .setRedirectsEnabled(false)
                .setResponseTimeout(Timeout.ofSeconds(properties.responseTimeoutSeconds()))
                .build();
        CloseableHttpClient httpClient = HttpClients.custom()
                .setConnectionManager(connectionManager)
                .setDefaultRequestConfig(requestConfig)
                .build();
        return new SafePageFetcher(httpClient, properties.maxContentBytes());
    }
}
