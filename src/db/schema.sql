SET NAMES utf8mb4;
-- 仅供新库初始化，所有时间戳按 UTC 写入
CREATE TABLE IF NOT EXISTS org_department(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,name VARCHAR(64) NOT NULL,parent_id BIGINT,manager_id BIGINT,INDEX(parent_id));
CREATE TABLE IF NOT EXISTS disp_attendance_group(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,name VARCHAR(64) UNIQUE NOT NULL,late_grace_min INT NOT NULL DEFAULT 10,
 early_leave_threshold_min INT NOT NULL DEFAULT 10,missing_punch_window_min INT NOT NULL DEFAULT 120,
 geofence_radius_meters INT NOT NULL DEFAULT 200,face_score_threshold DECIMAL(5,4) NOT NULL DEFAULT .85,
 idempotency_window_min INT NOT NULL DEFAULT 5,is_default BOOLEAN NOT NULL DEFAULT FALSE,version INT NOT NULL DEFAULT 0,
 default_slot INT AS (IF(is_default,1,NULL)) STORED UNIQUE, audit JSON);
CREATE TABLE IF NOT EXISTS org_employee(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,emp_no VARCHAR(32) NOT NULL UNIQUE,name VARCHAR(64) NOT NULL,
 department_id BIGINT NOT NULL,phone VARCHAR(32),entry_date DATE NOT NULL,status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
 attendance_group_id BIGINT,photo_ref VARCHAR(255),photo_version INT DEFAULT 0,photo_origin VARCHAR(12),
 FOREIGN KEY(department_id) REFERENCES org_department(id),FOREIGN KEY(attendance_group_id) REFERENCES disp_attendance_group(id));
CREATE TABLE IF NOT EXISTS sys_user(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,username VARCHAR(64) NOT NULL UNIQUE,password_hash VARCHAR(100),role VARCHAR(24) NOT NULL,
 employee_id BIGINT NOT NULL UNIQUE,status VARCHAR(16) DEFAULT 'ACTIVE',failed_attempts INT DEFAULT 0,locked_until DATETIME,
 token_hash CHAR(64) UNIQUE,expires_at DATETIME, FOREIGN KEY(employee_id) REFERENCES org_employee(id));
CREATE TABLE IF NOT EXISTS org_face_consent(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,employee_id BIGINT NOT NULL,photo_version INT NOT NULL,purpose VARCHAR(32) NOT NULL,
 granted_at DATETIME NOT NULL,revoked_at DATETIME,INDEX(employee_id,photo_version));
CREATE TABLE IF NOT EXISTS sched_shift_template(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,name VARCHAR(64) UNIQUE NOT NULL,start_time TIME NOT NULL,end_time TIME NOT NULL,
 late_grace_min INT,early_leave_threshold_min INT,cross_day BOOLEAN,work_hours DECIMAL(5,2),break_start TIME,break_end TIME);
CREATE TABLE IF NOT EXISTS sched_schedule(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,employee_id BIGINT NOT NULL,shift_id BIGINT NOT NULL,work_date DATE NOT NULL,
 status VARCHAR(16) DEFAULT 'ACTIVE',source VARCHAR(16),shift_snapshot JSON NOT NULL,end_at_utc DATETIME NOT NULL,
 settled_at DATETIME,audit JSON,UNIQUE(employee_id,work_date),INDEX(work_date),INDEX(settled_at,end_at_utc));
CREATE TABLE IF NOT EXISTS sched_swap_assignment(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,employee_id BIGINT NOT NULL,work_date DATE NOT NULL,to_shift_id BIGINT NOT NULL,
 assigned_by BIGINT,revoked_at DATETIME,UNIQUE(employee_id,work_date,to_shift_id));
CREATE TABLE IF NOT EXISTS sched_shift_swap_request(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,employee_id BIGINT NOT NULL,assignment_id BIGINT NOT NULL,approver_id BIGINT,work_date DATE NOT NULL,
 from_shift_id BIGINT NOT NULL,to_shift_id BIGINT NOT NULL,reason VARCHAR(255),status VARCHAR(16) DEFAULT 'PENDING',INDEX(employee_id,work_date));
CREATE TABLE IF NOT EXISTS chk_geofence_config(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,office_name VARCHAR(64),lat DECIMAL(10,7),lng DECIMAL(10,7),radius_meters INT);
CREATE TABLE IF NOT EXISTS chk_attendance_record(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,employee_id BIGINT NOT NULL,work_date DATE NOT NULL,direction ENUM('IN','OUT') NOT NULL,
 check_time DATETIME(3) NOT NULL,requested_type VARCHAR(16) NOT NULL,check_type VARCHAR(16) NOT NULL,wifi_ssid VARCHAR(64),
 location_name VARCHAR(128),location_source VARCHAR(24),face_score DECIMAL(5,4),status VARCHAR(16) NOT NULL,idempotency_key VARCHAR(128) UNIQUE,is_demo BOOLEAN DEFAULT FALSE,
 valid_direction VARCHAR(3) AS (IF(status IN ('VALID','DEGRADED'),direction,NULL)) STORED,
 UNIQUE KEY uk_emp_date_valid_direction(employee_id,work_date,valid_direction),INDEX(work_date));
CREATE TABLE IF NOT EXISTS disp_attendance_rule(
 id BIGINT PRIMARY KEY,late_grace_min INT,early_leave_threshold_min INT,missing_punch_window_min INT,absenteeism_enabled BOOLEAN);
CREATE TABLE IF NOT EXISTS disp_attendance_exception(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,employee_id BIGINT NOT NULL,work_date DATE NOT NULL,type VARCHAR(20) NOT NULL,
 detail VARCHAR(255),missing_direction VARCHAR(3),rule_snapshot JSON,source_record_id BIGINT,
 handled BOOLEAN DEFAULT FALSE,handle_type VARCHAR(32) DEFAULT 'NONE',handled_by BIGINT,UNIQUE(employee_id,work_date,type));
CREATE TABLE IF NOT EXISTS disp_makeup_request(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,employee_id BIGINT NOT NULL,work_date DATE NOT NULL,exception_id BIGINT NOT NULL,
 direction VARCHAR(3) NOT NULL,target_time DATETIME NOT NULL,reason VARCHAR(255),evidence_url VARCHAR(255),approver_id BIGINT,
 status VARCHAR(16) DEFAULT 'PENDING',comment VARCHAR(255),pending BIGINT AS (IF(status='PENDING',exception_id,NULL)) STORED UNIQUE,
 INDEX(employee_id,work_date));
CREATE TABLE IF NOT EXISTS disp_daily_statistics(
 employee_id BIGINT NOT NULL,work_date DATE NOT NULL,result VARCHAR(16),work_minutes INT NOT NULL,work_days INT NOT NULL,
 rule_snapshot JSON NOT NULL,revision INT DEFAULT 0,PRIMARY KEY(employee_id,work_date),INDEX(work_date));
CREATE TABLE IF NOT EXISTS disp_site_message(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,employee_id BIGINT NOT NULL,exception_id BIGINT NOT NULL,body VARCHAR(512),
 created_at DATETIME NOT NULL,read_at DATETIME,UNIQUE(employee_id,exception_id),INDEX(employee_id,created_at));
CREATE TABLE IF NOT EXISTS rep_monthly_report(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,month CHAR(7) NOT NULL,department_id BIGINT NOT NULL DEFAULT 0,
 generated_at DATETIME,status VARCHAR(16),need_recompute BOOLEAN DEFAULT TRUE,revision INT DEFAULT 0,UNIQUE(month,department_id));
CREATE TABLE IF NOT EXISTS rep_report_detail(
 id BIGINT PRIMARY KEY AUTO_INCREMENT,report_id BIGINT NOT NULL,employee_id BIGINT NOT NULL,work_days INT,
 late_times INT,early_times INT,missing_times INT,absent_days INT,work_minutes INT,exception_count INT,
 UNIQUE(report_id,employee_id));
