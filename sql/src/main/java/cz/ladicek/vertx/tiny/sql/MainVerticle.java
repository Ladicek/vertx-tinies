package cz.ladicek.vertx.tiny.sql;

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
import io.vertx.pgclient.PgBuilder;
import io.vertx.sqlclient.Pool;
import io.vertx.sqlclient.Row;
import io.vertx.sqlclient.Tuple;
import io.vertx.tracing.opentelemetry.OpenTelemetryOptions;
import io.vertx.tracing.opentelemetry.OpenTelemetryTracingFactory;

import java.time.Duration;
import java.util.Map;

public class MainVerticle extends VerticleBase {
    // https://www.jaegertracing.io/docs/2.23/getting-started/
    // docker run -it --rm --name jaeger -p 16686:16686 -p 4317:4317 -p 4318:4318 -p 5778:5778 -p 9411:9411 cr.jaegertracing.io/jaegertracing/jaeger:2.23.0
    // open http://localhost:16686/

    // https://docs.victoriametrics.com/victoriametrics/quick-start/#starting-vm-single-via-docker
    // docker run -it --rm --name victoriametrics -p 8428:8428 victoriametrics/victoria-metrics:v1.157.0
    // open http://localhost:8428/vmui

    // docker run -it --rm --name postgresql -e POSTGRES_PASSWORD=postgres -p 5432:5432 postgres:19
    // docker run -it --rm --link postgresql:db -e ADMINER_DESIGN=ng9 -p 9090:8080 adminer:latest
    // open http://localhost:9090/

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
    public Future<?> start() {
        Pool client = PgBuilder.pool()
                .connectingTo("postgresql://postgres:postgres@localhost:5432/postgres")
                .using(vertx)
                .build();

        client.query("create table data (key varchar(100) primary key, value varchar(100))").execute()
                .onFailure(System.err::println);

        Router router = Router.router(vertx);

        router.route(HttpMethod.GET, "/:key").handler(ctx -> {
            String key = ctx.pathParam("key");
            client.withTransaction(conn -> {
                return conn.preparedQuery("select value from data where key = $1")
                        .execute(Tuple.of(key));
            }).onSuccess(rows -> {
                if (rows.rowCount() == 0) {
                    ctx.response().setStatusCode(404).end();
                } else {
                    Row row = rows.iterator().next();
                    ctx.end(row.getString(0));
                }
            }).onFailure(ctx::fail);
        });

        router.route(HttpMethod.POST, "/:key").handler(BodyHandler.create()).handler(ctx -> {
            String key = ctx.pathParam("key");
            String value = ctx.body().asString();
            client.withTransaction(conn -> {
                return conn.preparedQuery("insert into data (key, value) values ($1, $2) on conflict (key) do update set value = excluded.value")
                        .execute(Tuple.of(key, value));
            }).onSuccess(response -> ctx.end()).onFailure(ctx::fail);
        });

        router.route(HttpMethod.DELETE, "/:key").handler(ctx -> {
            String key = ctx.pathParam("key");
            client.withTransaction(conn -> {
                return conn.preparedQuery("delete from data where key = $1")
                        .execute(Tuple.of(key));
            }).onSuccess(response -> ctx.end()).onFailure(ctx::fail);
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
