import com.wanchangxin.attendance.AttendanceApplication;
import java.time.*;
import org.springframework.boot.SpringApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * 隔离演示专用的北京时间九点十二分时钟，不写入应用包
 */
final class DemoClock {
  /**
   * 仅对已指定的本机演示环境启用固定时钟
   *
   * @param args 启动参数
   */
  public static void main(String[] args) {
    if (!"local-demo".equals(System.getenv("N7_CLOCK"))) throw new IllegalStateException();
    new SpringApplication(AttendanceApplication.class, DemoClock.class).run(args);
  }

  @Bean
  @Primary
  Clock demoTime() {
    var zone = ZoneId.of("Asia/Shanghai");
    return Clock.fixed(LocalDate.now(zone).atTime(9, 12).atZone(zone).toInstant(), ZoneOffset.UTC);
  }
}
