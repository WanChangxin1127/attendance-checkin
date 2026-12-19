package com.wanchangxin.face;

import ai.onnxruntime.*;
import java.nio.FloatBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import org.dromara.easyai.entity.ThreeChannelMatrix;

/** 仅对本次采集的人脸区域运行独立单帧防伪模型 */
final class Liveness implements AutoCloseable {
  private static final float[] MEAN = {151.2405f, 119.5950f, 107.8395f};
  private static final float[] SCALE = {63.0105f, 56.4570f, 55.0035f};
  private final OrtEnvironment env = OrtEnvironment.getEnvironment();
  private final OrtSession session;

  Liveness(Path models) throws OrtException {
    try (var opts = new OrtSession.SessionOptions()) {
      opts.setIntraOpNumThreads(1);
      opts.setInterOpNumThreads(1);
      session = env.createSession(models.resolve("anti-spoof-mn3.onnx").toString(), opts);
    }
  }

  boolean passes(ThreeChannelMatrix crop) throws Exception {
    var channels = java.util.List.of(crop.getMatrixR(), crop.getMatrixG(), crop.getMatrixB());
    float[] input = new float[3 * 128 * 128];
    try {
      for (int c = 0; c < 3; c++) {
        var m = channels.get(c);
        for (int i = 0; i < 128; i++) {
          double x = (i + 0.5) * (m.getX() - 1) / 128;
          int r = (int) x;
          for (int j = 0; j < 128; j++) {
            double y = (j + 0.5) * (m.getY() - 1) / 128;
            int s = (int) y;
            double top = (1 + s - y) * m.getNumber(r, s) + (y - s) * m.getNumber(r, s + 1);
            double bottom =
                (1 + s - y) * m.getNumber(r + 1, s) + (y - s) * m.getNumber(r + 1, s + 1);
            double pixel = ((1 + r - x) * top + (x - r) * bottom) * 255;
            input[(c * 128 + i) * 128 + j] = ((float) pixel - MEAN[c]) / SCALE[c];
          }
        }
      }
      try (var tensor =
              OnnxTensor.createTensor(env, FloatBuffer.wrap(input), new long[] {1, 3, 128, 128});
          var result = session.run(Map.of("actual_input_1", tensor))) {
        var probabilities = ((OnnxTensor) result.get("output1").orElseThrow()).getFloatBuffer();
        return probabilities.remaining() == 2
            && probabilities.get(0) > 0.5f
            && probabilities.get(0) <= 1
            && probabilities.get(1) >= 0
            && probabilities.get(1) < 0.5f;
      }
    } finally {
      Arrays.fill(input, 0);
    }
  }

  /** 释放模型会话 */
  @Override
  public void close() throws OrtException {
    session.close();
  }
}
