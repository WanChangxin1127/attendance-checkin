// EasyAi-Face 466472b，Apache-2.0。考勤版仅保留推理，限制单人并返回防伪用的人脸区域。详见 META-INF/NOTICE.txt
package cn.myeasyai.core.face;

import cn.myeasyai.core.tools.Tools;
import java.util.*;
import org.dromara.easyai.config.RZ;
import org.dromara.easyai.entity.Box;
import org.dromara.easyai.entity.ThreeChannelMatrix;
import org.dromara.easyai.matrixTools.Matrix;
import org.dromara.easyai.matrixTools.MatrixOperation;
import org.dromara.easyai.nerveEntity.SensoryNerve;
import org.dromara.easyai.tools.NMS;
import org.dromara.easyai.yolo.*;

/**
 * 人脸信息
 *
 * @author lidapeng
 */
public class Face {
  private final YoloConfig yoloConfig = new YoloConfig();
  private final MatrixOperation matrixOperation = new MatrixOperation();
  private final TypeBody trTypeBody;
  // 与上游 FaceTestConfig 和预训练模型保持一致
  private final int pictureWidth = 480, pictureHeight = 640;
  private final int faceWidth = pictureWidth / 3, faceHeight = pictureHeight / 3;
  private final int lastXSize = 20, lastYSize = 15, moveSize = 70;
  private final double trustTh = 0.055, trust = 0.49;
  private final Matrix averageFeatures;
  private final ThreeChannelMatrix avgLBP;

  /**
   * 初始化人脸定位模型和平均脸
   *
   * @param model 上游预训练定位模型
   * @param avg 平均脸矩阵
   */
  public Face(YoloModel model, ThreeChannelMatrix avg) throws Exception {
    yoloConfig.setContainIouTh(0.2);
    yoloConfig.setWindowWidth(faceWidth);
    yoloConfig.setWindowHeight(faceHeight);
    yoloConfig.setRegular(0.01);
    yoloConfig.setRegularModel(RZ.L1);
    averageFeatures = getMatrixE(avg);
    avgLBP = avg.cutChannel((int) (avg.getX() * 0.1), 0, (int) (avg.getX() * 0.6), avg.getY());
    trTypeBody = Tools.getTypeBody(model.getTypeModels().getFirst(), yoloConfig);
  }

  private Box getBox(
      int i,
      int j,
      int maxX,
      int maxY,
      TypeBody typeBody,
      double distX,
      double distY,
      double pWidth,
      double pHeight,
      double trust) {
    boolean des = false;
    double centerX = i - distX * pictureHeight;
    double centerY = j - distY * pictureHeight;
    int width = (int) typeBody.getRealWidth(pWidth);
    int height = (int) typeBody.getRealHeight(pHeight);
    int realX = (int) (centerX - height / 2);
    int realY = (int) (centerY - width / 2);
    if (realX < 0) {
      des = true;
    }
    if (realY < 0) {
      des = true;
    }
    if (realX + height > maxX) {
      des = true;
    }
    if (realY + width > maxY) {
      des = true;
    }
    Box box = null;
    if (!des && trust > this.trust) {
      box = new Box();
      box.setX(realX);
      box.setY(realY);
      box.setxSize(height);
      box.setySize(width);
      box.setConfidence(trust);
      box.setTypeID(typeBody.getTypeID());
    }
    return box;
  }

  private ThreeChannelMatrix uniform(ThreeChannelMatrix threeChannelMatrix) throws Exception {
    if (threeChannelMatrix.getX() == pictureHeight && threeChannelMatrix.getY() == pictureWidth) {
      return threeChannelMatrix;
    }
    ThreeChannelMatrix sTrMatrix = threeChannelMatrix.scale(true, pictureWidth);
    ThreeChannelMatrix myThreeMatrix = Tools.fillColor(sTrMatrix, pictureHeight, pictureWidth);
    if (myThreeMatrix == null) {
      myThreeMatrix = sTrMatrix;
    }
    return myThreeMatrix;
  }

  /**
   * 定位单张人脸并提取特征，无法确认单人时返回空值
   *
   * @param face 输入照片矩阵
   * @param eventID 推理事件编号
   */
  public FaceMessage look(ThreeChannelMatrix face, long eventID) throws Exception {
    ThreeChannelMatrix th = uniform(face); // 缩放人脸 将人脸缩放到标准尺寸
    int x = th.getX();
    int y = th.getY();
    List<Box> trBoxes = new ArrayList<>();
    NMS nms = new NMS(yoloConfig.getIouTh());
    int width = yoloConfig.getWindowWidth();
    int height = yoloConfig.getWindowHeight();
    for (int i = 0; i <= x - height; i += height) {
      for (int j = 0; j <= y - width; j += width) {
        PositionBack trPositionBack = new PositionBack();
        ThreeChannelMatrix myTh = th.cutChannel(i, j, height, width);
        List<SensoryNerve> trSensoryNerves = trTypeBody.getPositonNerveManager().getSensoryNerves();
        Tools.infer(eventID, trSensoryNerves, myTh, trPositionBack);
        Box trBox =
            getBox(
                i,
                j,
                x,
                y,
                trTypeBody,
                trPositionBack.getDistX(),
                trPositionBack.getDistY(),
                trPositionBack.getWidth(),
                trPositionBack.getHeight(),
                trPositionBack.getTrust());
        if (trBox != null) {
          trBoxes.add(trBox);
        }
      }
    }
    if (trBoxes.isEmpty()) return null;
    List<Box> boxes = nms.start(trBoxes);
    if (boxes.size() != 1) return null;
    return secondCorrect(boxes.getFirst(), th);
  }

  private FaceMessage secondCorrect(Box box, ThreeChannelMatrix pic) throws Exception { // 做二次修正
    int bx = pic.getX();
    int by = pic.getY();
    int x = box.getX();
    int y = box.getY();
    int minX = x - moveSize;
    int maxX = x + moveSize;
    int minY = y - moveSize;
    int maxY = y + moveSize;
    int xSize = box.getxSize();
    int ySize = box.getySize();
    if (minX < 0) {
      minX = 0;
    }
    if (maxX >= bx - xSize) {
      maxX = bx - xSize - 1;
    }
    if (minY < 0) {
      minY = 0;
    }
    if (maxY >= by - ySize) {
      maxY = by - ySize - 1;
    }
    // 原版粒子群定位每次会随机初始化。沿用同一距离函数，按固定步长逐级细化，保证重复核验一致

    int realX = x, realY = y;
    double best = Double.POSITIVE_INFINITY;
    int radius = moveSize;
    for (int step : new int[] {20, 5, 1}) {
      int cx = realX, cy = realY;
      for (int i = Math.max(minX, cx - radius); i <= Math.min(maxX, cx + radius); i += step) {
        for (int j = Math.max(minY, cy - radius); j <= Math.min(maxY, cy + radius); j += step) {
          double distance =
              matrixOperation.getEDistByMatrix(
                  lookFace(pic.cutChannel(i, j, xSize, ySize)), averageFeatures);
          if (distance < best) {
            best = distance;
            realX = i;
            realY = j;
          }
        }
      }
      radius = step / 2 + 1;
    }

    ThreeChannelMatrix tm = pic.cutChannel(realX, realY, xSize, ySize);
    ThreeChannelMatrix sTrMatrix = tm.scale(true, faceWidth);
    ThreeChannelMatrix myThreeMatrix = Tools.fillColor(sTrMatrix, faceHeight, faceWidth);
    if (myThreeMatrix == null) {
      myThreeMatrix = sTrMatrix;
    }
    int XSize = (int) (myThreeMatrix.getX() * 0.6);
    int YSize = myThreeMatrix.getY();
    myThreeMatrix = myThreeMatrix.cutChannel((int) (myThreeMatrix.getX() * 0.1), 0, XSize, YSize);
    if (!(myThreeMatrix.getDist(avgLBP) < trustTh)) return null;
    return new FaceMessage(myThreeMatrix.getLBPMatrix(), myThreeMatrix, tm);
  }

  private Matrix lookFace(ThreeChannelMatrix picture) throws Exception {
    ThreeChannelMatrix sTrMatrix = picture.scale(true, faceWidth);
    ThreeChannelMatrix myThreeMatrix = Tools.fillColor(sTrMatrix, faceHeight, faceWidth);
    if (myThreeMatrix == null) {
      myThreeMatrix = sTrMatrix;
    }
    return getMatrixE(myThreeMatrix);
  }

  private Matrix getMatrixE(ThreeChannelMatrix subMatrix) throws Exception {
    int x = subMatrix.getX();
    int y = subMatrix.getY();
    int XStep = x / lastXSize + 1;
    int YStep = y / lastYSize + 1;
    Matrix matrixR = subMatrix.getMatrixR();
    Matrix matrixG = subMatrix.getMatrixG();
    Matrix matrixB = subMatrix.getMatrixB();
    Matrix myMatrix = new Matrix(lastXSize, lastYSize);
    for (int i = 0; i <= x - XStep; i += XStep) {
      for (int j = 0; j <= y - YStep; j += YStep) {
        double tr = matrixR.getSonOfMatrix(i, j, XStep, YStep).getAVG();
        double tg = matrixG.getSonOfMatrix(i, j, XStep, YStep).getAVG();
        double tb = matrixB.getSonOfMatrix(i, j, XStep, YStep).getAVG();
        double value = tr + tg + tb;
        int tx = i / XStep;
        int ty = j / YStep;
        myMatrix.setNub(tx, ty, value);
      }
    }
    return matrixOperation.softMaxByMatrix(myMatrix);
  }
}
