package com.wanchangxin.face;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

class MatcherTest {
  private static byte[] encode(BufferedImage image, String format) throws IOException {
    var out = new ByteArrayOutputStream();
    assertTrue(ImageIO.write(image, format, out));
    return out.toByteArray();
  }

  private static BufferedImage sample(String file, String sha) throws Exception {
    var bytes = Files.readAllBytes(Path.of(System.getenv("FACE_SAMPLES"), file));
    assertEquals(
        sha,
        HexFormat.of()
            .withUpperCase()
            .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
    return ImageIO.read(new ByteArrayInputStream(bytes));
  }

  @Test
  void invalidInputNeverReachesLiveness() throws Exception {
    var matcher = new Matcher();
    byte[] blank = encode(new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB), "png");
    var image = new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB);
    var graphics = image.createGraphics();
    graphics.setColor(java.awt.Color.WHITE);
    graphics.fillRect(0, 0, 256, 256);
    graphics.dispose();
    byte[] white = encode(image, "png");
    LiveCheck unexpected = crop -> fail("Unexpected liveness call");
    assertNull(matcher.score(blank, new byte[] {1, 2, 3}, unexpected));
    assertNull(matcher.score(blank, blank, unexpected));
    assertNull(matcher.score(blank, white, unexpected));
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "FACE_SAMPLES", matches = ".+")
  void verifySyntheticFaces() throws Exception {
    var matcher = new Matcher();
    var grid =
        sample("grid.png", "505FA8B7D269BC8C39355B12404A4CF7E53523EDA2837F8756F6B4A725E6CCBD");
    var views =
        sample("eg3d.jpeg", "B82C5641297668DF725416C115E6092C9E7896DFD0F5329600B231F61C0EEACF");
    var front = encode(views.getSubimage(512, 0, 256, 256), "jpg");
    var side = encode(views.getSubimage(512, 256, 256, 256), "jpg");
    try (var live = new Liveness(Path.of(System.getenv("FACE_MODELS")))) {
      var score = matcher.score(front, side, live::passes);
      assertNotNull(score);
      assertTrue(score >= 0.85 && score <= 1, "Unexpected same-person score: " + score);
      assertEquals(score, matcher.score(front, side, live::passes));
      assertNull(matcher.score(front, side, crop -> false));
      assertNull(matcher.score(front, front, live::passes));
      assertNull(
          matcher.score(front, encode(grid.getSubimage(0, 0, 512, 256), "png"), crop -> true));
      double max = 0;
      int compared = 0;
      for (int i = 0; i < 12; i++) {
        var other = encode(grid.getSubimage((i % 4) * 256, (i / 4) * 256, 256, 256), "jpg");
        var different = matcher.score(front, other, crop -> true);
        if (different != null) {
          assertTrue(different < 0.85, "Unexpected different-person score: " + different);
          max = Math.max(max, different);
          compared++;
        }
      }
      assertTrue(compared > 0);
      for (int[] cell : new int[][] {{0, 0}, {1, 1}, {0, 2}, {1, 0}, {3, 1}, {4, 2}}) {
        var img = grid.getSubimage(cell[0] * 256, cell[1] * 256, 256, 256);
        assertNull(
            matcher.score(
                encode(img, "png"), encode(img, "jpg"), crop -> fail("Re-encoded replay")));
      }
      System.out.printf(
          "Synthetic verification: same=%.6f differentMax=%.6f compared=%d%n",
          score, max, compared);
      // 仅在显式指定的全新演示目录生成测试底图，禁止覆盖档案
      var output = System.getenv("FACE_FIXTURES_OUT");
      if (output != null) {
        var dest = Files.createDirectory(Path.of(output));
        Files.createDirectory(dest.resolve("1"));
        Files.write(dest.resolve("1/demo-sample.img"), front, StandardOpenOption.CREATE_NEW);
        Files.write(dest.resolve("capture.jpg"), side, StandardOpenOption.CREATE_NEW);
        Files.write(
            dest.resolve("different.jpg"),
            encode(grid.getSubimage(0, 0, 256, 256), "jpg"),
            StandardOpenOption.CREATE_NEW);
      }
    }
  }
}
