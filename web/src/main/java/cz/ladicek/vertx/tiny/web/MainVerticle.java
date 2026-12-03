package cz.ladicek.vertx.tiny.web;

import io.vertx.core.Future;
import io.vertx.core.VerticleBase;
import io.vertx.core.Vertx;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.client.WebClient;
import io.vertx.ext.web.codec.BodyCodec;

public class MainVerticle extends VerticleBase {
    public static void main(String[] args) {
        Vertx vertx = Vertx.vertx();
        vertx.deployVerticle(new MainVerticle());
    }

    @Override
    public Future<?> start() throws Exception {
        Router router = Router.router(vertx);
        WebClient client = WebClient.create(vertx);

        router.get("/client").handler(ctx -> {
            client.get(8080, "localhost", "/hello")
                    .as(BodyCodec.string())
                    .send()
                    .onSuccess(response -> ctx.end("Got: " + response.body()))
                    .onFailure(ctx::fail);
        });

        router.get("/hello").handler(ctx -> {
            String name = ctx.queryParams().get("name");
            ctx.end("Hello " + (name != null ? name : "world"));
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
