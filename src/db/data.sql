SET NAMES utf8mb4;
-- 演示种子可重复执行，已有记录和密码不覆盖
INSERT IGNORE INTO org_department VALUES (1,'产品研发部',NULL,4),(2,'人力资源部',NULL,5);
INSERT IGNORE INTO disp_attendance_group(id,name,is_default) VALUES (1,'标准考勤组',1);
INSERT IGNORE INTO disp_attendance_rule VALUES(1,10,10,120,1);
INSERT IGNORE INTO org_employee(id,emp_no,name,department_id,entry_date,photo_ref,photo_version) VALUES
 (1,'E001','林知夏',1,'2025-05-01','demo-sample',1),(2,'E002','孟舟',1,'2025-07-01',NULL,0),
 (3,'E003','夏雨',2,'2025-08-01',NULL,0),(4,'E004','周明远',1,'2025-03-01',NULL,0),
 (5,'E005','许珊',2,'2025-02-01',NULL,0),(6,'E006','系统管理员',2,'2025-01-01',NULL,0);
INSERT IGNORE INTO sys_user(id,username,role,employee_id) VALUES
 (1,'employee','EMPLOYEE',1),(2,'employee2','EMPLOYEE',2),(3,'employee3','EMPLOYEE',3),
 (4,'manager','SUPERVISOR',4),(5,'hr','HR_ADMIN',5),(6,'admin','SYS_ADMIN',6);
INSERT IGNORE INTO sched_shift_template VALUES (1,'标准日班','09:00','18:00',NULL,NULL,0,8,'12:00','13:00'),(2,'跨日夜班','23:00','07:00',NULL,NULL,1,8,NULL,NULL);
INSERT IGNORE INTO chk_geofence_config VALUES(1,'上海办公区',31.2304,121.4737,200);
INSERT IGNORE INTO sched_swap_assignment(employee_id,work_date,to_shift_id,assigned_by)
 VALUES (1,DATE(UTC_TIMESTAMP()+INTERVAL 8 HOUR)+INTERVAL 1 DAY,2,4);
INSERT IGNORE INTO sched_schedule(employee_id,shift_id,work_date,source,shift_snapshot,end_at_utc)
SELECT e.id,1,d.dt,'BATCH',JSON_OBJECT('name','标准日班','start','09:00','end','18:00','restStart','12:00','restEnd','13:00'),TIMESTAMP(d.dt,'10:00:00')
FROM org_employee e CROSS JOIN (SELECT DATE(UTC_TIMESTAMP()+INTERVAL 8 HOUR) dt UNION ALL SELECT DATE(UTC_TIMESTAMP()+INTERVAL 8 HOUR)+INTERVAL 1 DAY) d
WHERE e.id BETWEEN 1 AND 6;
