package com.wanchangxin.attendance.infrastructure.acl;

import static com.wanchangxin.attendance.domain.shared.Check.*;

import com.fasterxml.jackson.databind.*;
import com.wanchangxin.attendance.domain.shared.*;
import java.time.*;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;

@Component
public class Verification {
  private final RestClient client;
  private final Environment env;

  /**
   * 初始化验证适配器
   * @param env 当前运行环境
   */
  public Verification(Environment env) {
    this.env = env;
    var http = new SimpleClientHttpRequestFactory();
    http.setConnectTimeout(1500);
    http.setReadTimeout(2500);
    client = RestClient.builder().requestFactory(http).build();
  }

  /**
   * 检查是否处于允许的模拟环境
   */
  public boolean mock() {
    return "mock".equals(env.getProperty("app.face.mode")) && env.matchesProfiles("dev", "test");
  }

  private JsonNode call(String url, Object input, String token) {
    if (!url.startsWith("https://")) return null;
    try {
      return client
          .post()
          .uri(url)
          .headers(
              h -> {
                if (!token.isBlank()) h.setBearerAuth(token);
              })
          .body(input)
          .retrieve()
          .body(JsonNode.class);
    } catch (Exception e) {
      LoggerFactory.getLogger(getClass())
          .warn("External verification unavailable: {}", e.getClass().getSimpleName());
      return null;
    }
  }

  /**
   * 使用已授权底图执行核身
   * @param emp 员工标识
   * @param photo 档案照片引用
   * @param capture 当次采集内容
   */
  public Double face(long emp, String photo, String capture) {
    if (mock()) return 0.93;
    if (!"sdk".equals(env.getProperty("app.face.mode"))) return null;
    require(!capture.isBlank() && capture.length() <= 3000000, 400, 9001);
    var r =
        call(
            env.getProperty("app.face.url", ""),
            Map.of("employeeId", emp, "photoRef", photo, "capture", capture),
            env.getProperty("FACE_SECRET", ""));
    if (r == null) return null;
    require(r.path("livenessPassed").asBoolean(false) && r.path("score").isNumber(), 403, 4003);
    return r.path("score").asDouble();
  }

  /**
   * 验证网络凭据和公司白名单
   * @param proof 可信网络凭据
   * @param employeeId 员工标识
   */
  public String wifi(String proof, long employeeId) {
    String provider = env.getProperty("app.wifi.trusted-provider", "disabled");
    require(!proof.isBlank() && proof.length() < 4096, 422, 4007);
    var r =
        call(
            provider,
            Map.of("proof", proof, "employeeId", employeeId),
            env.getProperty("WIFI_SECRET", ""));
    require(r != null && r.path("verified").asBoolean(false), 422, 4007);
    String ssid = r.path("ssid").asText("");
    require(
        !ssid.isBlank()
            && Arrays.stream(env.getProperty("app.wifi.allowlist", "").split(","))
                .map(String::trim)
                .anyMatch(ssid::equals),
        403,
        4008);
    return ssid;
  }

  /**
   * 生成脱敏提醒并提供模板兜底
   * @param type 业务类型
   * @param detail 脱敏异常摘要
   */
  public String reminder(String type, String detail) {
    var r =
        call(
            env.getProperty("app.reminder-url", ""),
            Map.of("type", type, "detail", detail),
            env.getProperty("HUNYUAN_KEY", ""));
    String s = r == null ? "" : r.path("message").asText("");
    return s.isBlank() || s.length() > 350 ? "请核对" + detail + "，如需更正可提交补卡申请。" : s;
  }
}
