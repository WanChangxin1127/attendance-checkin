package com.wanchangxin.attendance.domain.checkin;

/**
 * 按球面距离校验办公地点
 * @param latitude 办公点纬度
 * @param longitude 办公点经度
 * @param radius 允许半径米数
 */
public record Geofence(double latitude, double longitude, int radius) {
  /**
   * 计算球面距离并与半径比较
   * @param lat 纬度
   * @param lng 经度
   */
  public boolean contains(double lat, double lng) {
    double a =
        Math.pow(Math.sin(Math.toRadians(lat - latitude) / 2), 2)
            + Math.cos(Math.toRadians(lat))
                * Math.cos(Math.toRadians(latitude))
                * Math.pow(Math.sin(Math.toRadians(lng - longitude) / 2), 2);
    return 12742000 * Math.asin(Math.sqrt(Math.min(1, a))) <= radius;
  }
}
