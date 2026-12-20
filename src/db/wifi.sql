-- 新库、存量库共用。精确区分大小写、重音和尾部空格
CREATE TABLE IF NOT EXISTS chk_wifi_network (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  ssid VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL UNIQUE,
  enabled BOOLEAN NOT NULL,
  version INT NOT NULL DEFAULT 1
);
-- 保留删除前的快照。首行是一次性导入标记，也是配置写入的互斥锁
CREATE TABLE IF NOT EXISTS chk_wifi_audit (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  network_id BIGINT,
  actor_id BIGINT,
  changed_at DATETIME(3) NOT NULL,
  before_value JSON,
  after_value JSON,
  INDEX(network_id, changed_at)
);
