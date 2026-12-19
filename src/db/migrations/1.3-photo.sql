-- 旧卷只增可空列。中断后可重跑，不更新任何历史记录
SET NAMES utf8mb4;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
 WHERE table_schema=DATABASE() AND table_name='org_employee' AND column_name='photo_origin'),
 'SELECT 1', 'ALTER TABLE org_employee ADD COLUMN photo_origin VARCHAR(12) NULL');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
 WHERE table_schema=DATABASE() AND table_name='chk_attendance_record' AND column_name='location_name'),
 'SELECT 1', 'ALTER TABLE chk_attendance_record ADD COLUMN location_name VARCHAR(128) NULL');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
 WHERE table_schema=DATABASE() AND table_name='chk_attendance_record' AND column_name='location_source'),
 'SELECT 1', 'ALTER TABLE chk_attendance_record ADD COLUMN location_source VARCHAR(24) NULL');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;
