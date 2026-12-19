package com.wanchangxin.face;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.*;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;

/** 仅监听本机回环地址，沿用考勤后端的 HTTPS 核身协议 */
public final class FaceServer {
  private static final ObjectMapper JSON =
      new ObjectMapper()
          .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
          .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
  private static final int MAX_PHOTO = 2_250_000;
  private static final int MAX_REQUEST = 3_100_000;
  private static final Map<String, Boolean> REJECTED = Map.of("livenessPassed", false);
  private final Semaphore gate = new Semaphore(1);
  private final byte[] auth;
  private final Path store;
  private final Matcher matcher;
  private final Liveness live;

  private FaceServer() throws Exception {
    var secret = required("FACE_SECRET");
    if (secret.length() < 32) throw new IllegalArgumentException("Service secret too short");
    auth = ("Bearer " + secret).getBytes(StandardCharsets.UTF_8);
    store = Path.of(required("PHOTO_STORE")).toRealPath();
    matcher = new Matcher();
    live = new Liveness(Path.of(required("FACE_MODELS")));
  }

  private static String required(String key) {
    String value = System.getenv(key);
    if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing " + key);
    return value;
  }

  private static SSLContext tls() throws Exception {
    var keys = KeyStore.getInstance("PKCS12");
    var password = required("FACE_PFX_PASSWORD").toCharArray();
    var factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    try (var in = Files.newInputStream(Path.of(required("FACE_PFX")))) {
      keys.load(in, password);
      factory.init(keys, password);
    } finally {
      Arrays.fill(password, '\0');
    }
    SSLContext context = SSLContext.getInstance("TLS");
    context.init(factory.getKeyManagers(), null, null);
    return context;
  }

  /**
   * 启动本机核身服务
   *
   * @param args 不接收命令行密钥
   */
  public static void main(String[] args) throws Exception {
    var context = tls();
    var service = new FaceServer();
    int port = Integer.parseInt(System.getenv().getOrDefault("FACE_PORT", "19445"));
    var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", port), 16);
    server.setHttpsConfigurator(new HttpsConfigurator(context));
    server.setExecutor(Executors.newFixedThreadPool(4));
    server.createContext("/", service::handle);
    Runtime.getRuntime()
        .addShutdownHook(
            new Thread(
                () -> {
                  server.stop(2);
                  try {
                    service.live.close();
                  } catch (Exception e) {
                    System.err.println("Failed to close model");
                  }
                }));
    server.start();
  }

  private void handle(HttpExchange exchange) throws IOException {
    try (exchange) {
      var path = exchange.getRequestURI().getPath();
      if ("/health".equals(path) && "GET".equals(exchange.getRequestMethod())) {
        respond(exchange, 200, Map.of("matcher", "EasyAi-Face"));
        return;
      }
      if (!"/face".equals(path) || !"POST".equals(exchange.getRequestMethod())) {
        respond(exchange, 404, null);
        return;
      }
      var header = exchange.getRequestHeaders().getFirst("Authorization");
      if (header == null || !MessageDigest.isEqual(auth, header.getBytes(StandardCharsets.UTF_8))) {
        respond(exchange, 401, null);
        return;
      }
      if (!gate.tryAcquire()) {
        respond(exchange, 503, null);
        return;
      }
      Object result;
      try {
        result = verify(exchange);
      } catch (JsonProcessingException | IllegalArgumentException e) {
        result = REJECTED;
      } catch (Exception e) {
        System.err.println("Face verification unavailable: " + e.getClass().getSimpleName());
        result = null;
      } finally {
        gate.release();
      }
      respond(exchange, result == null ? 503 : 200, result);
    }
  }

  private Object verify(HttpExchange exchange) throws Exception {
    byte[] body = exchange.getRequestBody().readNBytes(MAX_REQUEST + 1);
    byte[] capture = null, reference = null;
    try {
      if (body.length > MAX_REQUEST) return REJECTED;
      var node = JSON.readTree(body);
      var id = node.path("employeeId");
      var ref = node.path("photoRef");
      var data = node.path("capture");
      if (!id.isIntegralNumber()
          || !id.canConvertToLong()
          || id.longValue() <= 0
          || !ref.isTextual()
          || !ref.textValue().matches("[a-zA-Z0-9_-]{1,100}")
          || !data.isTextual()
          || data.textValue().length() > 3_000_000) return REJECTED;
      capture = Base64.getDecoder().decode(data.textValue());
      if (capture.length == 0 || capture.length > MAX_PHOTO) return REJECTED;
      var path = store.resolve(Long.toString(id.longValue())).resolve(ref.textValue() + ".img");
      if (!path.toRealPath().equals(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
        return null;
      try (var file = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
        reference = file.readNBytes(MAX_PHOTO + 1);
      }
      if (reference.length == 0 || reference.length > MAX_PHOTO) return REJECTED;
      var score = matcher.score(reference, capture, live::passes);
      return score == null ? REJECTED : Map.of("livenessPassed", true, "score", score);
    } finally {
      Arrays.fill(body, (byte) 0);
      if (reference != null) Arrays.fill(reference, (byte) 0);
      if (capture != null) Arrays.fill(capture, (byte) 0);
    }
  }

  private static void respond(HttpExchange exchange, int status, Object result) throws IOException {
    if (result == null) {
      exchange.sendResponseHeaders(status, -1);
      return;
    }
    var bytes = JSON.writeValueAsBytes(result);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.getResponseHeaders().set("Cache-Control", "no-store");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
  }
}
