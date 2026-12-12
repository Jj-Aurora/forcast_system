-- 种子数据：软件工程课程测试数据（prototype-plan.md PD-24）
-- 来源：2026-12-11 用户指示「把我课程像图片一样先少添加点测试数据可以不一样都是软件工程的课」：
--       仿课程页目录分组（专业核心课/专业方向课/实践课）结构，内容可与示例不同，均为软件工程方向课程。
-- 范围：既有课程体系「软件工程 2026-2027 V1.0」（curriculum，REQ-21）下增量 4 门课 + 8 课程模块 + 8 技能知识点，
--       每课 2 模块、每模块 1 知识点；仅少量新增标记（AC-34 is_new）用于展示「新增」徽标。
-- 标签关联（REQ-22/AC-28）：仅关联现存标准技能标签（data_db.standard_skill_tag：Java、智能体（Agent）），
--       词表按 2026-12-11 用户裁决保持现状，不扩充；标签不存在时关联自动跳过（不报错、不造 ID）。
-- 幂等：可重复执行——curriculum/course/skill_knowledge_point 命中唯一键即跳过；
--       course_module 无唯一键，按 (课程编码, 模块名) NOT EXISTS 去重；knowledge_point_tag_rel 命中 uk_kp_tag 即跳过。
USE course_db;

-- 课程体系：已存在（软件工程 2026-2027 V1.0）则跳过
INSERT IGNORE INTO curriculum (major_name, academic_year, version_no, remark)
VALUES ('软件工程', '2026-2027', 'V1.0', '软件工程专业课程体系');

-- 课程（owner_user_id=4 与既有课程负责人一致，逻辑引用 user_db.sys_user.id）
INSERT IGNORE INTO course
  (curriculum_id, course_name, course_code, catalog, semester, credit, hours, owner_user_id, objective, syllabus, is_new)
SELECT cur.id, t.course_name, t.course_code, t.catalog, t.semester, t.credit, t.hours, 4, t.objective, t.syllabus, t.is_new
FROM (
  SELECT '软件工程' AS course_name, 'SE-201' AS course_code, '专业核心课' AS catalog, '2026-2027-1' AS semester,
         4.0 AS credit, 64 AS hours,
         '掌握软件工程化方法，具备需求分析、系统设计、实现与验证的工程能力' AS objective,
         '软件过程与生命周期、需求分析与建模、体系结构与详细设计、编码实现、测试验证、部署与运维' AS syllabus,
         0 AS is_new
  UNION ALL SELECT '面向对象程序设计', 'SE-203', '专业核心课', '2026-2027-1', 3.0, 48,
         '掌握面向对象分析设计与实现，能够完成可维护的面向对象程序开发',
         '类与对象、封装继承多态、接口与抽象、常用设计模式、面向对象工程实践', 0
  UNION ALL SELECT '软件需求分析与设计', 'SE-301', '专业方向课', '2026-2027-2', 3.0, 48,
         '掌握需求工程与交互设计方法，能够独立完成需求规格与原型设计',
         '需求获取、用例建模、需求规格说明、界面原型设计、交互流程设计', 0
  UNION ALL SELECT '软件工程综合实训', 'SE-401', '实践课', '2026-2027-2', 4.0, 64,
         '在真实项目中综合运用软件工程方法，完成从计划到交付的完整工程实践',
         '项目计划与迭代管理、敏捷开发实践、版本控制与代码评审、智能辅助编码、交付与复盘', 1
) t
JOIN curriculum cur
  ON cur.major_name = '软件工程' AND cur.academic_year = '2026-2027' AND cur.version_no = 'V1.0';

-- 课程模块（无唯一键：按 (课程编码, 模块名) NOT EXISTS 去重）
INSERT INTO course_module (course_id, module_name, sort_no, is_new)
SELECT c.id, m.module_name, m.sort_no, m.is_new
FROM (
  SELECT 'SE-201' AS course_code, '需求工程' AS module_name, 1 AS sort_no, 0 AS is_new
  UNION ALL SELECT 'SE-201', '系统设计', 2, 0
  UNION ALL SELECT 'SE-203', '面向对象基础', 1, 0
  UNION ALL SELECT 'SE-203', '设计模式', 2, 0
  UNION ALL SELECT 'SE-301', '需求建模', 1, 0
  UNION ALL SELECT 'SE-301', '交互设计', 2, 0
  UNION ALL SELECT 'SE-401', '项目实战', 1, 1
  UNION ALL SELECT 'SE-401', '智能开发实训', 2, 1
) m
JOIN course c ON c.course_code = m.course_code
WHERE NOT EXISTS (
  SELECT 1 FROM course_module cm WHERE cm.course_id = c.id AND cm.module_name = m.module_name
);

-- 技能知识点（uk_skp_code 幂等；名称单字段不拆分，REQ-22）
INSERT IGNORE INTO skill_knowledge_point (module_id, skill_point_code, name, ability_goal, is_new)
SELECT cm.id, k.skill_point_code, k.name, k.ability_goal, k.is_new
FROM (
  SELECT 'SE-201' AS course_code, '需求工程' AS module_name, 'KP-SE-001' AS skill_point_code,
         '软件需求分析与建模' AS name,
         '能够运用 UML 与用户故事获取、表达并确认软件需求' AS ability_goal, 0 AS is_new
  UNION ALL SELECT 'SE-201', '系统设计', 'KP-SE-002', '软件体系结构与设计模式',
         '能够针对业务场景选择合理的架构风格与设计原则', 0
  UNION ALL SELECT 'SE-203', '面向对象基础', 'KP-SE-003', '类与对象建模',
         '能够运用封装、继承与多态完成面向对象建模与实现', 0
  UNION ALL SELECT 'SE-203', '设计模式', 'KP-SE-004', '创建型与结构型模式应用',
         '能够识别开发场景并应用常用创建型、结构型设计模式', 0
  UNION ALL SELECT 'SE-301', '需求建模', 'KP-SE-005', '需求获取与用例建模',
         '能够通过访谈、原型与用例分析获取并验证需求', 0
  UNION ALL SELECT 'SE-301', '交互设计', 'KP-SE-006', '界面原型与交互设计',
         '能够设计低保真原型并清晰表达关键交互流程', 0
  UNION ALL SELECT 'SE-401', '项目实战', 'KP-SE-007', '敏捷项目计划与迭代管理',
         '能够制定迭代计划并跟踪项目进度、质量与风险', 0
  UNION ALL SELECT 'SE-401', '智能开发实训', 'KP-SE-008', '智能辅助编码实践',
         '能够运用智能编码工具生成、审查与优化代码', 1
) k
JOIN course c ON c.course_code = k.course_code
JOIN course_module cm ON cm.course_id = c.id AND cm.module_name = k.module_name;

-- 知识点标签关联（仅现存标准标签；uk_kp_tag 幂等；标签不存在则该行跳过）
INSERT IGNORE INTO knowledge_point_tag_rel (knowledge_point_id, standard_tag_id)
SELECT kp.id, t.id
FROM (
  SELECT 'KP-SE-003' AS skill_point_code, 'Java' AS tag_name
  UNION ALL SELECT 'KP-SE-008', '智能体（Agent）'
) k
JOIN skill_knowledge_point kp ON kp.skill_point_code = k.skill_point_code
JOIN data_db.standard_skill_tag t ON t.tag_name = k.tag_name;
