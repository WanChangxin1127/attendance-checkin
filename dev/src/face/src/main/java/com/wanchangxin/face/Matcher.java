package com.wanchangxin.face;

import cn.myeasyai.core.face.*;
import com.fasterxml.jackson.databind.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.dromara.easyai.entity.ThreeChannelMatrix;
import org.dromara.easyai.matrixTools.Matrix;
import org.dromara.easyai.tools.Picture;

/** 单次核验只比对本人的两张照片，不注册人脸或缓存特征 */
final class Matcher {
  private final Face engine;

  Matcher() throws Exception {
    ImageIO.setUseCache(false);
    try (var avg = Matcher.class.getResourceAsStream("/avgFace.png");
        var model = Matcher.class.getResourceAsStream("/face.json")) {
      var mapper = new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
      var yolo =
          mapper.treeToValue(
              mapper.readTree(model).required("yoloModel"),
              org.dromara.easyai.yolo.YoloModel.class);
      engine = new Face(yolo, Picture.getThreeMatrix(avg, false));
    }
  }

  Double score(byte[] reference, byte[] capture, LiveCheck live) throws Exception {
    var current = decode(capture);
    var known = decode(reference);
    if (current == null || known == null || replay(current, known)) return null;
    var sample = extract(current);
    if (sample == null || !live.passes(sample.crop())) return null;
    var base = extract(known);
    if (base == null) return null;
    double value = similarity(base, sample);
    return Double.isFinite(value) ? Math.clamp(value, 0, 1) : null;
  }

  private FaceMessage extract(BufferedImage image) throws Exception {
    // 直接读取 RGB 分量避免二次编码，不创建临时图片文件
    int w = image.getWidth(), h = image.getHeight();
    var input = new ThreeChannelMatrix();
    input.setX(h);
    input.setY(w);
    input.setMatrixR(new Matrix(h, w));
    input.setMatrixG(new Matrix(h, w));
    input.setMatrixB(new Matrix(h, w));
    input.setH(new Matrix(h, w));
    for (int i = 0; i < h; i++)
      for (int j = 0; j < w; j++) {
        int pixel = image.getRGB(j, i);
        input.getMatrixR().setNub(i, j, ((pixel >> 16) & 255) / 255d);
        input.getMatrixG().setNub(i, j, ((pixel >> 8) & 255) / 255d);
        input.getMatrixB().setNub(i, j, (pixel & 255) / 255d);
      }
    return engine.look(input, 1);
  }

  private static BufferedImage decode(byte[] bytes) {
    try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
      var it = ImageIO.getImageReaders(input);
      if (!it.hasNext()) return null;
      var reader = it.next();
      try {
        if (!java.util.Set.of("JPEG", "PNG")
            .contains(reader.getFormatName().toUpperCase(java.util.Locale.ROOT))) return null;
        reader.setInput(input, true, true);
        int w = reader.getWidth(0), h = reader.getHeight(0);
        if (w < 64
            || h < 64
            || w > 8192
            || h > 8192
            || (long) w * h > 16000000
            || h > 3 * w
            || w > 3 * h) return null;
        double scale = Math.min(1, 640d / Math.max(w, h));
        return resize(reader.read(0), (int) (w * scale), (int) (h * scale));
      } finally {
        reader.dispose();
      }
    } catch (IOException | IllegalArgumentException e) {
      return null;
    }
  }

  private static BufferedImage resize(BufferedImage image, int w, int h) {
    var dest = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    var graphics = dest.createGraphics();
    try {
      graphics.setRenderingHint(
          RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
      graphics.drawImage(image, 0, 0, w, h, null);
      return dest;
    } finally {
      graphics.dispose();
    }
  }

  private static boolean replay(BufferedImage a, BufferedImage b) {
    var left = resize(a, 32, 32);
    var right = resize(b, 32, 32);
    int sum = 0;
    for (int y = 0; y < 32; y++)
      for (int x = 0; x < 32; x++) {
        int u = left.getRGB(x, y), v = right.getRGB(x, y);
        for (int c = 0; c < 24; c += 8) sum += Math.abs(((u >> c) & 255) - ((v >> c) & 255));
      }
    return sum <= 8 * 32 * 32 * 3;
  }

  // 按位置统计局部二值模式，使用巴氏系数衡量两个归一化直方图的重叠程度
  private static int[] histogram(Matrix lbp) throws Exception {
    int[] bins = new int[4 * 4 * 10];
    for (int i = 0; i < lbp.getX(); i++)
      for (int j = 0; j < lbp.getY(); j++) {
        int code = (int) lbp.getNumber(i, j);
        int changes = Integer.bitCount(code ^ (((code << 1) | (code >> 7)) & 255));
        int cell = (i * 4 / lbp.getX()) * 4 + j * 4 / lbp.getY();
        bins[cell * 10 + (changes <= 2 ? Integer.bitCount(code) : 9)]++;
      }
    return bins;
  }

  private static double similarity(FaceMessage a, FaceMessage b) throws Exception {
    var left = histogram(a.feature());
    var right = histogram(b.feature());
    double sum = 0;
    for (int i = 0; i < left.length; i++) sum += Math.sqrt(left[i] * right[i]);
    double texture = sum / (a.feature().getX() * a.feature().getY());
    double distance = a.channel().getDist(b.channel());
    // 用对齐区域的三通道差异修正纹理分数，避免相近纹理直接判为同人
    return texture / (1 + 3 * distance);
  }
}
