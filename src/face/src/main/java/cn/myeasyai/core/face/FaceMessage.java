// EasyAi-Face 466472b，Apache-2.0。考勤版仅保留推理，限制单人并返回防伪用的人脸区域。详见 META-INF/NOTICE.txt
package cn.myeasyai.core.face;

import org.dromara.easyai.entity.ThreeChannelMatrix;
import org.dromara.easyai.matrixTools.Matrix;

/**
 * 人脸识别相关信息
 *
 * @author lidapeng
 */
public record FaceMessage(Matrix feature, ThreeChannelMatrix channel, ThreeChannelMatrix crop) {}
