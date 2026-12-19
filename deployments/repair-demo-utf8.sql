-- 只修复旧版演示种子按 latin1 误读的精确字节序列，手工改名和真实业务数据均跳过
SET NAMES utf8mb4;
START TRANSACTION;
UPDATE org_department SET name='产品研发部' WHERE id=1 AND HEX(name)=HEX(CONVERT(CONVERT(0xe4baa7e59381e7a094e58f91e983a8 USING latin1) USING utf8mb4));
UPDATE org_department SET name='人力资源部' WHERE id=2 AND HEX(name)=HEX(CONVERT(CONVERT(0xe4babae58a9be8b584e6ba90e983a8 USING latin1) USING utf8mb4));
UPDATE org_employee SET name='林知夏' WHERE id=1 AND emp_no='E001' AND HEX(name)=HEX(CONVERT(CONVERT(0xe69e97e79fa5e5a48f USING latin1) USING utf8mb4));
UPDATE org_employee SET name='孟舟' WHERE id=2 AND emp_no='E002' AND HEX(name)=HEX(CONVERT(CONVERT(0xe5ad9fe8889f USING latin1) USING utf8mb4));
UPDATE org_employee SET name='夏雨' WHERE id=3 AND emp_no='E003' AND HEX(name)=HEX(CONVERT(CONVERT(0xe5a48fe99ba8 USING latin1) USING utf8mb4));
UPDATE org_employee SET name='周明远' WHERE id=4 AND emp_no='E004' AND HEX(name)=HEX(CONVERT(CONVERT(0xe591a8e6988ee8bf9c USING latin1) USING utf8mb4));
UPDATE org_employee SET name='许珊' WHERE id=5 AND emp_no='E005' AND HEX(name)=HEX(CONVERT(CONVERT(0xe8aeb8e78f8a USING latin1) USING utf8mb4));
UPDATE org_employee SET name='系统管理员' WHERE id=6 AND emp_no='E006' AND HEX(name)=HEX(CONVERT(CONVERT(0xe7b3bbe7bb9fe7aea1e79086e59198 USING latin1) USING utf8mb4));
UPDATE disp_attendance_group SET name='标准考勤组' WHERE id=1 AND HEX(name)=HEX(CONVERT(CONVERT(0xe6a087e58786e88083e58ba4e7bb84 USING latin1) USING utf8mb4));
UPDATE sched_shift_template SET name='标准日班' WHERE id=1 AND HEX(name)=HEX(CONVERT(CONVERT(0xe6a087e58786e697a5e78fad USING latin1) USING utf8mb4));
UPDATE sched_shift_template SET name='跨日夜班' WHERE id=2 AND HEX(name)=HEX(CONVERT(CONVERT(0xe8b7a8e697a5e5a49ce78fad USING latin1) USING utf8mb4));
UPDATE chk_geofence_config SET office_name='上海办公区' WHERE id=1 AND HEX(office_name)=HEX(CONVERT(CONVERT(0xe4b88ae6b5b7e58a9ee585ace58cba USING latin1) USING utf8mb4));
UPDATE sched_schedule SET shift_snapshot=JSON_SET(shift_snapshot,'$.name','标准日班') WHERE shift_id=1 AND employee_id BETWEEN 1 AND 6 AND HEX(shift_snapshot->>'$.name')=HEX(CONVERT(CONVERT(0xe6a087e58786e697a5e78fad USING latin1) USING utf8mb4));
COMMIT;
