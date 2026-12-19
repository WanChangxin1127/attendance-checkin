package com.wanchangxin.attendance.api;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.application.identity.Sessions;
import com.wanchangxin.attendance.domain.shared.*;
import jakarta.servlet.http.*;
import java.time.*;
import java.util.*;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;

/**
 * 逐请求重查账号状态和权限
 */
@Configuration
class Access implements WebMvcConfigurer, HandlerInterceptor {
  private final Sessions sessions;

  Access(Sessions sessions) {
    this.sessions = sessions;
  }

  /**
   * 注册业务接口鉴权
   *
   * @param registry 拦截器注册表
   */
  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry.addInterceptor(this).addPathPatterns("/api/**").excludePathPatterns("/api/auth/login");
  }

  /**
   * 验证令牌并绑定当前用户
   * @param request 请求或申请标识
   * @param response 响应对象
   * @param handler 目标处理器
   */
  @Override
  public boolean preHandle(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    request.setAttribute("actor", sessions.current(request.getHeader("Authorization")));
    return true;
  }
}
