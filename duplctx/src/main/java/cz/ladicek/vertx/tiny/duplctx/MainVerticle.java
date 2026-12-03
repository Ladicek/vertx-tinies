package cz.ladicek.vertx.tiny.duplctx;

import io.vertx.core.Future;
import io.vertx.core.VerticleBase;
import io.vertx.core.Vertx;
import io.vertx.core.internal.ContextInternal;
import io.vertx.ext.web.Router;

public class MainVerticle extends VerticleBase {
    public static void main(String[] args) {
        Vertx vertx = Vertx.vertx();
        vertx.deployVerticle(new MainVerticle());
    }

    @Override
    public Future<?> start() {
        Router router = Router.router(vertx);

        router.get("/").handler(ctx -> {
            System.out.println("!!! 1 " + Thread.currentThread().getName() + " -> " + describeCurrentContext());
            vertx.executeBlocking(() -> {
                //delay(100);
                System.out.println("!!! 2 " + Thread.currentThread().getName() + " -> " + describeCurrentContext());
                return null;
            }).onComplete(result -> {
                System.out.println("!!! 3 " + Thread.currentThread().getName() + " -> " + describeCurrentContext());
                ctx.end("Hello");
            });
            //delay(100);
            System.out.println("!!! 4 " + Thread.currentThread().getName() + " -> " + describeCurrentContext());
        });

        return vertx.createHttpServer()
                .requestHandler(router)
                .listen(8080)
                .map(server -> {
                    System.out.println("HTTP server started on port " + server.actualPort());
                    return server;
                });
    }

    private static void delay(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    private static String describeCurrentContext() {
        ContextInternal ctx = ContextInternal.current();
        return str(ctx);
    }

    private static String str(Object obj) {
        if (obj == null) {
            return "<null>";
        }
        return obj.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(obj));
    }
}
