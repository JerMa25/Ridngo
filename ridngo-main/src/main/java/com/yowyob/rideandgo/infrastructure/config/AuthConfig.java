package com.yowyob.rideandgo.infrastructure.config;

import com.yowyob.rideandgo.domain.ports.out.AuthPort;
import com.yowyob.rideandgo.domain.ports.out.CacheInvalidationPort;
import com.yowyob.rideandgo.domain.ports.out.ExternalUserPort;
import com.yowyob.rideandgo.domain.ports.out.KernelOrganizationPort;
import com.yowyob.rideandgo.domain.ports.out.UserRepositoryPort;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.FakeAuthAdapter;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.FakeKernelOrganizationAdapter;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.FakeUserAdapter;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.KernelOrganizationAdapter;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.RemoteAuthAdapter;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.RemoteUserAdapter;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.AuthApiClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.KernelOAuthApiClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.KernelOrganizationApiClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveRedisTemplate;

@Configuration
public class AuthConfig {

    @Bean
    @ConditionalOnProperty(name = "application.auth.mode", havingValue = "fake")
    public AuthPort fakeAuthPort() {
        return new FakeAuthAdapter();
    }

    @Bean
    @ConditionalOnProperty(name = "application.auth.mode", havingValue = "remote", matchIfMissing = true)
    public AuthPort remoteAuthPort(AuthApiClient authApiClient,
            KernelOAuthApiClient kernelOAuthApiClient,
            CacheInvalidationPort cacheInvalidationPort,
            @Value("${application.sso.portal-url}") String portalUrl,
            @Value("${application.kernel.client-id}") String clientId,
            @Value("${application.kernel.api-key}") String clientSecret) {
        return new RemoteAuthAdapter(authApiClient, kernelOAuthApiClient, cacheInvalidationPort, portalUrl,
                clientId, clientSecret);
    }

    @Bean
    @ConditionalOnProperty(name = "application.auth.mode", havingValue = "fake")
    public ExternalUserPort fakeUserPort(UserRepositoryPort userRepositoryPort) {
        return new FakeUserAdapter(userRepositoryPort);
    }

    @Bean
    @ConditionalOnProperty(name = "application.auth.mode", havingValue = "remote", matchIfMissing = true)
    public ExternalUserPort remoteUserPort(AuthApiClient authApiClient,
            ReactiveRedisTemplate<String, Object> redisTemplate) {
        return new RemoteUserAdapter(authApiClient, redisTemplate);
    }

    @Bean
    @ConditionalOnProperty(name = "application.auth.mode", havingValue = "fake")
    public KernelOrganizationPort fakeKernelOrganizationPort() {
        return new FakeKernelOrganizationAdapter();
    }

    @Bean
    @ConditionalOnProperty(name = "application.auth.mode", havingValue = "remote", matchIfMissing = true)
    public KernelOrganizationPort remoteKernelOrganizationPort(KernelOrganizationApiClient client,
            @Value("${application.kernel.space.organization-service:TRANSPORT}") String organizationService,
            @Value("${application.kernel.space.legal-form:}") String legalForm) {
        return new KernelOrganizationAdapter(client, organizationService, legalForm);
    }
}
