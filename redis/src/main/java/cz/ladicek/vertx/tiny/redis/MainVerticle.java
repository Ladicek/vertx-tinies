package cz.ladicek.vertx.tiny.redis;

import io.micrometer.core.instrument.Clock;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.registry.otlp.OtlpConfig;
import io.micrometer.registry.otlp.OtlpMeterRegistry;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.vertx.core.Future;
import io.vertx.core.VerticleBase;
import io.vertx.core.Vertx;
import io.vertx.core.VertxOptions;
import io.vertx.core.http.HttpMethod;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.handler.BodyHandler;
import io.vertx.micrometer.MicrometerMetricsFactory;
import io.vertx.micrometer.MicrometerMetricsOptions;
import io.vertx.redis.client.Redis;
import io.vertx.redis.client.RedisAPI;
import io.vertx.tracing.opentelemetry.OpenTelemetryOptions;
import io.vertx.tracing.opentelemetry.OpenTelemetryTracingFactory;

import java.time.Duration;
import java.util.List;
import java.util.Map;

public class MainVerticle extends VerticleBase {
    // https://www.jaegertracing.io/docs/2.23/getting-started/
    // docker run -it --rm --name jaeger -p 16686:16686 -p 4317:4317 -p 4318:4318 -p 5778:5778 -p 9411:9411 cr.jaegertracing.io/jaegertracing/jaeger:2.23.0
    // open http://localhost:16686/

    // https://docs.victoriametrics.com/victoriametrics/quick-start/#starting-vm-single-via-docker
    // docker run -it --rm --name victoriametrics -p 8428:8428 victoriametrics/victoria-metrics:v1.157.0
    // open http://localhost:8428/vmui

    // https://redis.io/docs/latest/operate/oss_and_stack/install/install-stack/docker/
    // docker run -it --rm --name redis -p 6379:6379 redis:8.12
    // https://redis.io/docs/latest/operate/redisinsight/install/install-on-docker/
    // docker run -it --rm --name redis-ui --link redis:redis -p 5540:5540 -e RI_REDIS_HOST=redis redis/redisinsight:3.10
    // open http://localhost:5540/

    public static void main(String[] args) {
        Resource resource = Resource.getDefault().merge(Resource.builder().put("service.name", "my-service").build());
        SdkTracerProvider tracerProvider = SdkTracerProvider.builder()
                .addSpanProcessor(BatchSpanProcessor.builder(OtlpGrpcSpanExporter.getDefault()).build())
                .setResource(resource)
                .build();
        OpenTelemetrySdk sdk = OpenTelemetrySdk.builder()
                .setTracerProvider(tracerProvider)
                .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
                .buildAndRegisterGlobal();

        OtlpConfig otlpConfig = new OtlpConfig() {
            @Override
            public String url() {
                return "http://localhost:8428/opentelemetry/v1/metrics";
            }

            @Override
            public Duration step() {
                return Duration.ofSeconds(10);
            }

            @Override
            public Map<String, String> resourceAttributes() {
                return Map.of("service.name", "my-service");
            }

            @Override
            public String get(String key) {
                return null;
            }
        };
        MeterRegistry otlpRegistry = new OtlpMeterRegistry(otlpConfig, Clock.SYSTEM);

        Vertx vertx = Vertx.builder()
                .with(new VertxOptions()
                        .setMetricsOptions(new MicrometerMetricsOptions().setEnabled(true).setJvmMetricsEnabled(true))
                        .setTracingOptions(new OpenTelemetryOptions()))
                .withMetrics(new MicrometerMetricsFactory(otlpRegistry))
                .withTracer(new OpenTelemetryTracingFactory(sdk))
                .build();
        vertx.deployVerticle(new MainVerticle());
    }

    @Override
    public Future<?> start() throws Exception {
        RedisAPI client = RedisAPI.api(Redis.createClient(vertx));

        Router router = Router.router(vertx);

        router.route(HttpMethod.GET, "/:key").handler(ctx -> {
            String key = ctx.pathParam("key");
            client.get(key)
                    .onSuccess(response -> {
                        if (response == null) {
                            ctx.response().setStatusCode(404).end();
                        } else {
                            ctx.end(response.toString());
                        }
                    })
                    .onFailure(ctx::fail);
        });

        router.route(HttpMethod.POST, "/:key").handler(BodyHandler.create()).handler(ctx -> {
            String key = ctx.pathParam("key");
            String value = ctx.body().asString();
            client.set(List.of(key, value))
                    .onSuccess(response -> ctx.end())
                    .onFailure(ctx::fail);
        });

        router.route(HttpMethod.DELETE, "/:key").handler(ctx -> {
            String key = ctx.pathParam("key");
            client.del(List.of(key))
                    .onSuccess(response -> ctx.end())
                    .onFailure(ctx::fail);
        });

        return vertx.createHttpServer()
                .requestHandler(router)
                .listen(8080)
                .map(server -> {
                    System.out.println("HTTP server started on port " + server.actualPort());
                    return server;
                });
    }
}
