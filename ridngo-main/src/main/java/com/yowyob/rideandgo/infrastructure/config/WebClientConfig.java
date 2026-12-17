package com.yowyob.rideandgo.infrastructure.config;

import com.yowyob.rideandgo.domain.ports.out.KernelSpaceRepositoryPort;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.AuthApiClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.FareCalculatorClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.KernelOAuthApiClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.KernelOrganizationApiClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.MapApiClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.NotificationApiClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.PaymentApiClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.SyndicateApiClient;
import com.yowyob.rideandgo.infrastructure.adapters.outbound.external.client.VehicleApiClient;

import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;


import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.support.WebClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Configuration
public class WebClientConfig {

    // Sans délai, une requête Kernel sans réponse bloquait la connexion indéfiniment (vu en test réel)
    // Connexions inactives fermées avant que le Kernel ne les coupe : réutiliser une connexion déjà
    // fermée côté Kernel ("connexion ré-initialisée") bloquait la requête jusqu'au délai d'attente.
    private final HttpClient httpClient = HttpClient.create(reactor.netty.resources.ConnectionProvider.builder("kernel")
                    .maxIdleTime(java.time.Duration.ofSeconds(20))
                    .maxLifeTime(java.time.Duration.ofMinutes(5))
                    .evictInBackground(java.time.Duration.ofSeconds(30))
                    .build())
            .wiretap(true)
            .option(io.netty.channel.ChannelOption.CONNECT_TIMEOUT_MILLIS, 10_000)
            // le Kernel répond parfois en 10 s+ sur /auth/discover-contexts
            .responseTimeout(java.time.Duration.ofSeconds(60));

    /** Mêmes délais pour tous les WebClient construits depuis le WebClient.Builder de Spring. */
    @Bean
    public org.springframework.boot.web.reactive.function.client.WebClientCustomizer kernelTimeouts() {
        return builder -> builder.clientConnector(new ReactorClientHttpConnector(httpClient));
    }

    // @Lazy : le dépôt R2DBC n'est résolu qu'au premier appel Kernel, pas à la construction des clients
    @org.springframework.beans.factory.annotation.Autowired
    @Lazy
    private KernelSpaceRepositoryPort kernelSpaceRepository;

    @Value("${application.kernel.client-id}")
    private String kernelClientId;

    @Value("${application.kernel.api-key}")
    private String kernelApiKey;

    @Value("${application.kernel.tenant-id:}")
    private String kernelTenantId;

    @Value("${application.payment.currency:XAF}")
    private String paymentCurrency;

    @Bean
    public PaymentApiClient paymentApiClient(WebClient.Builder builder,
            @Value("${application.payment.url}") String url) {
        WebClient webClient = builder
                .baseUrl(url)
                .filter(kernelAuthFilter())
                .filter(addBearerToken())
                .filter(kernelSessionExpired())
                .build();
        WebClientAdapter adapter = WebClientAdapter.create(webClient);
        return HttpServiceProxyFactory.builderFor(adapter).build().createClient(PaymentApiClient.class);
    }

    @Bean
    public FareCalculatorClient fareCalculatorClient(WebClient.Builder builder,
            @Value("${application.fare.url}") String url,
            @Value("${application.fare.api-key}") String apiKey) {

        WebClient webClient = builder
                .baseUrl(url)
                .defaultHeader("Authorization", "ApiKey " + apiKey)
                .build();

        WebClientAdapter adapter = WebClientAdapter.create(webClient);
        return HttpServiceProxyFactory.builderFor(adapter).build().createClient(FareCalculatorClient.class);
    }

    @Bean
    public AuthApiClient authApiClient(WebClient.Builder builder,
            @Value("${application.auth.url}") String url) {

        WebClient webClient = builder
                .baseUrl(url)
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .filter(kernelAuthFilter())
                .filter(addBearerToken())
                .filter(logRequest())
                .build();

        WebClientAdapter adapter = WebClientAdapter.create(webClient);
        HttpServiceProxyFactory factory = HttpServiceProxyFactory.builderFor(adapter).build();
        return factory.createClient(AuthApiClient.class);
    }

    /**
     * Échange du code YowAuth (POST /oauth2/token) : client_id / client_secret dans le corps, ni Bearer ni
     * en-têtes d'application, et aucune journalisation (le corps porte la clé et les jetons).
     */
    @Bean
    public KernelOAuthApiClient kernelOAuthApiClient(WebClient.Builder builder,
            @Value("${application.auth.url}") String url) {
        // connecteur sans wiretap : même en DEBUG, ni la clé ni les jetons n'arrivent dans les journaux
        HttpClient quiet = HttpClient.create()
                .option(io.netty.channel.ChannelOption.CONNECT_TIMEOUT_MILLIS, 10_000)
                .responseTimeout(java.time.Duration.ofSeconds(30));
        WebClient webClient = builder.baseUrl(url).clientConnector(new ReactorClientHttpConnector(quiet)).build();
        return HttpServiceProxyFactory.builderFor(WebClientAdapter.create(webClient)).build()
                .createClient(KernelOAuthApiClient.class);
    }

    /** Business actor, organisation freelance et agence de l'utilisateur, créés avec SON token. */
    @Bean
    public KernelOrganizationApiClient kernelOrganizationApiClient(WebClient.Builder builder,
            @Value("${application.auth.url}") String url) {
        WebClient webClient = builder
                .baseUrl(url)
                .filter(kernelAuthFilter())
                .filter(addBearerToken())
                .filter(logRequest())
                .build();
        return HttpServiceProxyFactory.builderFor(WebClientAdapter.create(webClient)).build()
                .createClient(KernelOrganizationApiClient.class);
    }

    /**
     * Un 401 du Kernel sur le wallet = session Kernel de l'utilisateur expirée ou révoquée (ex. reconnexion
     * dans un autre portail Yowyob). Remonté en 401 (et non 500) pour que le front rafraîchisse la session.
     */
    private ExchangeFilterFunction kernelSessionExpired() {
        return ExchangeFilterFunction.ofResponseProcessor(response -> response.statusCode().value() == 401
                ? response.releaseBody().then(Mono.error(new com.yowyob.rideandgo.domain.exception.AuthenticationFailedException(
                        "Votre session Yowyob a expiré : reconnectez-vous.")))
                : Mono.just(response));
    }

    private ExchangeFilterFunction logRequest() {
        return (request, next) -> {
            log.info("🚀 [WebClient Outbound] {} {}", request.method(), request.url());
            request.headers().forEach((name, values) -> values.forEach(value -> {
                String maskedValue = (name.equalsIgnoreCase("Authorization") || name.equalsIgnoreCase("X-Api-Key"))
                        ? "********"
                        : value;
                log.info("   🧩 Header: {}={}", name, maskedValue);
            }));
            return next.exchange(request);
        };
    }

    /**
     * Emails, SMS, WhatsApp et push passent par notification-core du Kernel, au nom de l'utilisateur qui
     * déclenche l'envoi : son Bearer et son organisation (sans X-Organization-Id les deliveries sont
     * refusées, ORGANIZATION_CONTEXT_REQUIRED).
     */
    @Bean
    public NotificationApiClient notificationApiClient(WebClient.Builder builder,
            @Value("${application.notification.url}") String url) {
        WebClient webClient = builder
                .baseUrl(url)
                .filter(kernelAuthFilter())
                .filter(addBearerToken())
                .filter(organizationContext())
                .build();

        WebClientAdapter adapter = WebClientAdapter.create(webClient);
        return HttpServiceProxyFactory.builderFor(adapter).build().createClient(NotificationApiClient.class);
    }

    @Bean
    public SyndicateApiClient syndicateApiClient(WebClient.Builder builder,
            @Value("${application.syndicate.url}") String url) {
        WebClient webClient = builder.baseUrl(url).filter(addBearerToken()).build();
        WebClientAdapter adapter = WebClientAdapter.create(webClient);
        return HttpServiceProxyFactory.builderFor(adapter).build().createClient(SyndicateApiClient.class);
    }

    /** Véhicules = ressources de l'organisation freelance du chauffeur, créées avec son token. */
    @Bean
    public VehicleApiClient vehicleApiClient(WebClient.Builder builder,
            @Value("${application.vehicle.url}") String url) {
        WebClient webClient = builder
                .baseUrl(url)
                .filter(kernelAuthFilter())
                .filter(addBearerToken())
                .filter(organizationContext())
                .build();
        WebClientAdapter adapter = WebClientAdapter.create(webClient);
        return HttpServiceProxyFactory.builderFor(adapter).build().createClient(VehicleApiClient.class);
    }

    /**
     * Yowyob Maps (map.yowyob.com) : identifiants de l'application, plus le jeton de l'utilisateur quand il y en
     * a un (les tuiles sont chargées sans). Délais courts : une tuile ou une suggestion en retard ne sert plus.
     * Pas de wiretap : il viderait chaque tuile binaire dans les traces.
     */
    @Bean("mapRawWebClient")
    public WebClient mapRawWebClient(WebClient.Builder builder,
            @Value("${application.map.url:https://map.yowyob.com}") String url) {
        HttpClient mapHttpClient = HttpClient.create()
                .option(io.netty.channel.ChannelOption.CONNECT_TIMEOUT_MILLIS, 5_000)
                .responseTimeout(java.time.Duration.ofSeconds(12));
        return builder
                .baseUrl(url)
                .clientConnector(new ReactorClientHttpConnector(mapHttpClient))
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(4 * 1024 * 1024))
                .filter(mapClientCredentials())
                .filter(userBearerIfAny())
                .build();
    }

    /**
     * Identifiants de l'application seuls, sans X-Tenant-Id ni X-Organization-Id : Yowyob Maps ne prend plus en
     * compte ni tenant ni organisation (le jeton Kernel de l'utilisateur, quand il y en a un, suit en Bearer).
     */
    private ExchangeFilterFunction mapClientCredentials() {
        return (request, next) -> next.exchange(ClientRequest.from(request)
                .headers(headers -> {
                    headers.set("X-Client-Id", kernelClientId);
                    headers.set("X-Api-Key", kernelApiKey);
                })
                .build());
    }

    /** Jeton de l'utilisateur connecté s'il y en a un, sinon la requête part telle quelle (sans alerte). */
    private ExchangeFilterFunction userBearerIfAny() {
        return (request, next) -> ReactiveSecurityContextHolder.getContext()
                .mapNotNull(ctx -> ctx.getAuthentication())
                .mapNotNull(auth -> auth.getCredentials() instanceof String token && !token.isBlank()
                        ? ClientRequest.from(request).headers(h -> h.setBearerAuth(token)).build()
                        : null)
                .defaultIfEmpty(request)
                .flatMap(next::exchange);
    }

    @Bean
    public MapApiClient mapApiClient(
            @org.springframework.beans.factory.annotation.Qualifier("mapRawWebClient") WebClient mapRawWebClient) {
        WebClientAdapter adapter = WebClientAdapter.create(mapRawWebClient);
        return HttpServiceProxyFactory.builderFor(adapter).build().createClient(MapApiClient.class);
    }

    /**
     * Injecte les credentials d'application cliente Kernel Core sur chaque requête
     * :
     * X-Client-Id + X-Api-Key (lus depuis application.kernel.client-id / api-key).
     */
    private ExchangeFilterFunction kernelAuthFilter() {
        return (request, next) -> currentUserTenant()
                .defaultIfEmpty(kernelTenantId == null ? "" : kernelTenantId)
                .flatMap(tenant -> next.exchange(ClientRequest.from(request)
                        .headers(headers -> {
                            headers.set("X-Client-Id", kernelClientId);
                            headers.set("X-Api-Key", kernelApiKey);
                            // X-Tenant-Id : tenant de l'utilisateur (son jeton YowAuth), sinon le tenant configuré
                            if (!tenant.isBlank()) {
                                headers.set("X-Tenant-Id", tenant);
                            }
                        })
                        .build()));
    }

    /**
     * Tenant de l'utilisateur connecté, lu dans son jeton YowAuth (claim tenantId) : chaque utilisateur travaille
     * dans l'espace Yowyob qu'il a choisi sur Yowyob One ID, RidnGo n'en impose aucun.
     */
    private static Mono<String> currentUserTenant() {
        return ReactiveSecurityContextHolder.getContext()
                .mapNotNull(ctx -> ctx.getAuthentication())
                .mapNotNull(auth -> auth.getCredentials() instanceof String token ? tenantOf(token) : null);
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JWT_JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    static String tenantOf(String jwt) {
        try {
            String[] parts = jwt.split("\\.");
            if (parts.length < 2) {
                return null;
            }
            var node = JWT_JSON.readTree(java.util.Base64.getUrlDecoder().decode(parts[1])).path("tenantId");
            return node.isValueNode() && !node.asText().isBlank() ? node.asText() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private ExchangeFilterFunction addBearerToken() {
        return (request, next) -> {
            String path = request.url().getPath();

            // Pas de Bearer ajouté : refresh est public, logout porte déjà le jeton à révoquer
            if (path.endsWith("/auth/refresh") || path.endsWith("/auth/logout")) {
                return next.exchange(request);
            }

            // Toujours le token de l'utilisateur pour qui on agit : il n'y a plus de compte de service.
            return ReactiveSecurityContextHolder.getContext()
                    .mapNotNull(ctx -> ctx.getAuthentication())
                    .mapNotNull(auth -> auth.getCredentials() instanceof String token && !token.isBlank()
                            ? ClientRequest.from(request).headers(h -> h.setBearerAuth(token)).build()
                            : null)
                    .switchIfEmpty(Mono.fromSupplier(() -> {
                        log.warn("⚠️ [WebClient] Appel Kernel {} sans utilisateur connecté : envoyé sans Bearer.", path);
                        return request;
                    }))
                    .flatMap(next::exchange);
        };
    }

    /**
     * Ajoute X-Organization-Id = organisation freelance de l'utilisateur connecté (table kernel_spaces), sauf
     * si l'appel précise déjà une organisation.
     */
    private ExchangeFilterFunction organizationContext() {
        return (request, next) -> {
            if (request.headers().containsKey("X-Organization-Id")) {
                return next.exchange(request);
            }
            return ReactiveSecurityContextHolder.getContext()
                    .mapNotNull(ctx -> ctx.getAuthentication() == null ? null : ctx.getAuthentication().getName())
                    .mapNotNull(WebClientConfig::uuidOrNull)
                    .flatMap(kernelSpaceRepository::findByUserId)
                    .mapNotNull(space -> space.organizationId() == null ? null
                            : ClientRequest.from(request)
                                    .header("X-Organization-Id", space.organizationId().toString())
                                    .build())
                    .switchIfEmpty(Mono.fromSupplier(() -> {
                        log.warn("⚠️ [WebClient] Pas d'organisation Kernel pour l'utilisateur courant ({}).",
                                request.url().getPath());
                        return request;
                    }))
                    .flatMap(next::exchange);
        };
    }

    private static java.util.UUID uuidOrNull(String value) {
        try {
            return java.util.UUID.fromString(value);
        } catch (Exception e) {
            return null;
        }
    }
}
