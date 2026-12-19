package com.wanchangxin.face;

import org.dromara.easyai.entity.ThreeChannelMatrix;

@FunctionalInterface
interface LiveCheck {
  boolean passes(ThreeChannelMatrix crop) throws Exception;
}
