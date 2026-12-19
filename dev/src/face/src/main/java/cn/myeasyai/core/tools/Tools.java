// EasyAi-Face 466472b，Apache-2.0。考勤版仅保留推理，限制单人并返回防伪用的人脸区域。详见 META-INF/NOTICE.txt
package cn.myeasyai.core.tools;

import java.util.List;
import org.dromara.easyai.entity.ThreeChannelMatrix;
import org.dromara.easyai.i.OutBack;
import org.dromara.easyai.matrixTools.Matrix;
import org.dromara.easyai.nerveEntity.SensoryNerve;
import org.dromara.easyai.yolo.TypeBody;
import org.dromara.easyai.yolo.TypeModel;
import org.dromara.easyai.yolo.YoloConfig;

public class Tools {

  /**
   * 载入上游模型的定位网络
   *
   * @param typeModel 人脸类型权重
   * @param yoloConfig 定位参数
   */
  public static TypeBody getTypeBody(TypeModel typeModel, YoloConfig yoloConfig) throws Exception {
    TypeBody typeBody =
        new TypeBody(yoloConfig, yoloConfig.getWindowWidth(), yoloConfig.getWindowHeight());
    typeBody.setTypeID(typeModel.getTypeID());
    typeBody.setMappingID(typeModel.getMappingID());
    typeBody.setMinWidth(typeModel.getMinWidth());
    typeBody.setMinHeight(typeModel.getMinHeight());
    typeBody.setMaxWidth(typeModel.getMaxWidth());
    typeBody.setMaxHeight(typeModel.getMaxHeight());
    typeBody.getPositonNerveManager().insertConvModel(typeModel.getPositionModel());
    return typeBody;
  }

  /**
   * 居中裁切或补齐高度
   *
   * @param picture 输入矩阵
   * @param heightSize 目标高度
   * @param widthSize 目标宽度
   */
  public static ThreeChannelMatrix fillColor(
      ThreeChannelMatrix picture, int heightSize, int widthSize) throws Exception {
    int myFaceHeight = picture.getX();
    int sub = myFaceHeight - heightSize;
    int fillHeight = sub / 2; // 高度差
    if (fillHeight == 0) {
      fillHeight = 1;
    }
    ThreeChannelMatrix fillMatrix = null;
    if (sub > 0) { // 剪切
      fillMatrix = picture.cutChannel(fillHeight, 0, heightSize, widthSize);
    } else if (sub < 0) { // 补0
      fillMatrix = getFaceMatrix(heightSize, widthSize);
      fillMatrix.fill(Math.abs(fillHeight), 0, picture);
    }
    return fillMatrix;
  }

  private static ThreeChannelMatrix getFaceMatrix(int height, int width) {
    ThreeChannelMatrix threeChannelMatrix = new ThreeChannelMatrix();
    Matrix matrixR = new Matrix(height, width);
    Matrix matrixG = new Matrix(height, width);
    Matrix matrixB = new Matrix(height, width);
    Matrix matrixH = new Matrix(height, width);
    threeChannelMatrix.setX(height);
    threeChannelMatrix.setY(width);
    threeChannelMatrix.setMatrixR(matrixR);
    threeChannelMatrix.setMatrixG(matrixG);
    threeChannelMatrix.setMatrixB(matrixB);
    threeChannelMatrix.setH(matrixH);
    return threeChannelMatrix;
  }

  /**
   * 将三个颜色通道送入定位网络
   *
   * @param eventID 推理事件编号
   * @param sensoryNerves 输入神经元
   * @param feature 图像矩阵
   * @param back 定位结果回调
   */
  public static void infer(
      long eventID, List<SensoryNerve> sensoryNerves, ThreeChannelMatrix feature, OutBack back)
      throws Exception {
    for (int i = 0; i < sensoryNerves.size(); i++) {
      Matrix p;
      switch (i) {
        case 0:
          p = feature.getMatrixR();
          break;
        case 1:
          p = feature.getMatrixG();
          break;
        default:
          p = feature.getMatrixB();
          break;
      }
      sensoryNerves.get(i).postMatrixMessage(eventID, p, false, null, back, false);
    }
  }
}
