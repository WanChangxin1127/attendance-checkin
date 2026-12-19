package com.wanchangxin.attendance;

import static org.junit.jupiter.api.Assertions.*;

import com.wanchangxin.attendance.domain.shared.Problem;
import com.wanchangxin.attendance.infrastructure.acl.Verification;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mock.env.MockEnvironment;

/** 显式启用后只访问本机演示服务，使用 MatcherTest 生成的合成样本 */
@EnabledIfEnvironmentVariable(named = "FACE_INTEGRATION", matches = "synthetic")
class FaceIntegrationTest {
  @Test
  void verifyOverHttps() throws Exception {
    int port = Integer.parseInt(System.getenv().getOrDefault("FACE_PORT", "19445"));
    var env =
        new MockEnvironment()
            .withProperty("app.face.mode", "sdk")
            .withProperty("app.face.url", "https://127.0.0.1:" + port + "/face")
            .withProperty("FACE_SECRET", System.getenv("FACE_SECRET"));
    var adapter = new Verification(env);
    var sample = Files.readAllBytes(Path.of(System.getenv("PHOTO_STORE"), "capture.jpg"));
    String capture = Base64.getEncoder().encodeToString(sample);
    var score = adapter.face(1, "demo-sample", capture);
    assertNotNull(score);
    assertTrue(score >= 0.85 && score <= 1);
    var rejection = assertThrows(Problem.class, () -> adapter.face(1, "demo-sample", "AQID"));
    assertEquals(4003, rejection.code);
    assertNull(adapter.face(2, "demo-sample", capture));
  }
}
