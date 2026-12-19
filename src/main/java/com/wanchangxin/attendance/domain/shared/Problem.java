package com.wanchangxin.attendance.domain.shared;

import java.util.Map;

/**
 * 封装可本地化的业务错误
 */
public final class Problem extends RuntimeException {
  /**
   * 请求状态与登记的异常码
   */
  public final int status, code;

  /**
   * 用于本地化提示的业务参数
   */
  public final Map<String, Object> data;

  /**
   * 初始化业务异常
   * @param status 响应状态
   * @param code 异常码
   * @param data 上下文数据
   */
  public Problem(int status, int code, Map<String, Object> data) {
    super("Business error " + code);
    this.status = status;
    this.code = code;
    this.data = data;
  }
}
