package com.wanchangxin.attendance;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 启动考勤服务和到期检查
 */
@EnableScheduling
@SpringBootApplication
public class AttendanceApplication {
  /**
   * 载入运行环境
   *
   * @param args 启动参数
   */
  public static void main(String[] args) {
    SpringApplication.run(AttendanceApplication.class, args);
  }

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }
}
