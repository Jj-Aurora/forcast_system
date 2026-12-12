-- 种子数据：标准技能标签六类分类与软件技能词表（prototype-plan.md PD-21）
-- 来源：2026-12-11 用户裁决「把我的数据库扩充一点关于软件的标签分类」，分类口径「增设软件研发类」；
--       spec.md#REQ-19/AC-25 六类固定：AI 工程、软件研发、基础架构与云服务、数据工程、测试与质量、安全合规与其他。
-- 词表口径：覆盖当前待映射软件类原始标签 + 常用软件技能（标准标签为具体技能标签，AC-25）；
--       非软件表达（标书制作/办公外设/CAD 等）不入词表，留待映射（宁缺毋滥，REQ-19）。
-- 幂等：可重复执行（INSERT IGNORE 命中 uk_category_name / standard_skill_tag.uk tag_name 即跳过）。
USE data_db;

-- 六类分类（sort_no 对齐 SkillTagCategory 枚举 1~6）
INSERT IGNORE INTO skill_tag_category (category_name, sort_no) VALUES
  ('AI 工程', 1),
  ('软件研发', 2),
  ('基础架构与云服务', 3),
  ('数据工程', 4),
  ('测试与质量', 5),
  ('安全合规与其他', 6);

-- 既有行仅订正排序号（PD-21 六类顺序）
UPDATE skill_tag_category SET sort_no = CASE category_name
  WHEN 'AI 工程' THEN 1 WHEN '软件研发' THEN 2 WHEN '基础架构与云服务' THEN 3
  WHEN '数据工程' THEN 4 WHEN '测试与质量' THEN 5 WHEN '安全合规与其他' THEN 6 END
WHERE category_name IN ('AI 工程','软件研发','基础架构与云服务','数据工程','测试与质量','安全合规与其他');

-- —— AI 工程 ——
INSERT IGNORE INTO standard_skill_tag (tag_name, category_id, status)
SELECT t.tag_name, c.id, 'ACTIVE' FROM (
  SELECT '大模型应用开发' AS tag_name UNION ALL SELECT '智能体开发' UNION ALL SELECT 'RAG 工程'
  UNION ALL SELECT '提示词工程' UNION ALL SELECT '大模型 API' UNION ALL SELECT '向量数据库'
  UNION ALL SELECT '机器学习' UNION ALL SELECT '深度学习' UNION ALL SELECT '自然语言处理'
  UNION ALL SELECT '计算机视觉' UNION ALL SELECT 'AI 辅助开发' UNION ALL SELECT 'GitHub Copilot'
) t JOIN skill_tag_category c ON c.category_name = 'AI 工程';

-- —— 软件研发 ——
INSERT IGNORE INTO standard_skill_tag (tag_name, category_id, status)
SELECT t.tag_name, c.id, 'ACTIVE' FROM (
  SELECT 'Java' AS tag_name UNION ALL SELECT 'Python' UNION ALL SELECT 'JavaScript'
  UNION ALL SELECT 'TypeScript' UNION ALL SELECT 'C++' UNION ALL SELECT 'Go'
  UNION ALL SELECT 'Vue' UNION ALL SELECT 'React' UNION ALL SELECT 'Node.js'
  UNION ALL SELECT 'Spring' UNION ALL SELECT 'MyBatis' UNION ALL SELECT 'HTML/CSS'
  UNION ALL SELECT 'Webpack' UNION ALL SELECT 'ECharts' UNION ALL SELECT '前端工程化'
  UNION ALL SELECT '微服务架构' UNION ALL SELECT '设计模式' UNION ALL SELECT '数据结构与算法'
  UNION ALL SELECT 'Git' UNION ALL SELECT 'Maven' UNION ALL SELECT 'RESTful API'
  UNION ALL SELECT '微信小程序'
) t JOIN skill_tag_category c ON c.category_name = '软件研发';

-- —— 基础架构与云服务 ——
INSERT IGNORE INTO standard_skill_tag (tag_name, category_id, status)
SELECT t.tag_name, c.id, 'ACTIVE' FROM (
  SELECT 'Linux' AS tag_name UNION ALL SELECT 'Windows' UNION ALL SELECT 'PowerShell'
  UNION ALL SELECT 'Docker' UNION ALL SELECT 'Kubernetes' UNION ALL SELECT 'Nginx'
  UNION ALL SELECT 'Kafka' UNION ALL SELECT 'RabbitMQ' UNION ALL SELECT 'CI/CD'
  UNION ALL SELECT 'DevOps' UNION ALL SELECT 'Jenkins' UNION ALL SELECT '云计算'
  UNION ALL SELECT '阿里云' UNION ALL SELECT 'VMware' UNION ALL SELECT '网络基础'
) t JOIN skill_tag_category c ON c.category_name = '基础架构与云服务';

-- —— 数据工程 ——
INSERT IGNORE INTO standard_skill_tag (tag_name, category_id, status)
SELECT t.tag_name, c.id, 'ACTIVE' FROM (
  SELECT 'MySQL' AS tag_name UNION ALL SELECT 'PostgreSQL' UNION ALL SELECT 'Oracle'
  UNION ALL SELECT 'SQL Server' UNION ALL SELECT 'MongoDB' UNION ALL SELECT 'Redis'
  UNION ALL SELECT 'SQL' UNION ALL SELECT '数据库设计' UNION ALL SELECT '数据仓库'
  UNION ALL SELECT 'ETL' UNION ALL SELECT '大数据处理' UNION ALL SELECT 'Hadoop'
  UNION ALL SELECT 'Spark' UNION ALL SELECT 'Flink' UNION ALL SELECT 'Hive'
  UNION ALL SELECT '数据治理' UNION ALL SELECT '数据分析'
) t JOIN skill_tag_category c ON c.category_name = '数据工程';

-- —— 测试与质量 ——
INSERT IGNORE INTO standard_skill_tag (tag_name, category_id, status)
SELECT t.tag_name, c.id, 'ACTIVE' FROM (
  SELECT '自动化测试' AS tag_name UNION ALL SELECT '性能测试' UNION ALL SELECT '接口测试'
  UNION ALL SELECT 'Selenium' UNION ALL SELECT 'Appium' UNION ALL SELECT 'JMeter'
  UNION ALL SELECT '测试用例设计' UNION ALL SELECT '单元测试' UNION ALL SELECT '质量保证'
  UNION ALL SELECT '缺陷管理'
) t JOIN skill_tag_category c ON c.category_name = '测试与质量';

-- —— 安全合规与其他 ——
INSERT IGNORE INTO standard_skill_tag (tag_name, category_id, status)
SELECT t.tag_name, c.id, 'ACTIVE' FROM (
  SELECT '网络安全' AS tag_name UNION ALL SELECT '数据安全合规' UNION ALL SELECT '信息安全'
  UNION ALL SELECT '等级保护' UNION ALL SELECT '项目管理' UNION ALL SELECT '需求分析'
  UNION ALL SELECT '敏捷开发' UNION ALL SELECT '文档写作'
) t JOIN skill_tag_category c ON c.category_name = '安全合规与其他';

-- 既有「Spring Boot」归位「软件研发」（PD-21 分类口径，仅改归属，映射与追溯不变）
UPDATE standard_skill_tag s
  JOIN skill_tag_category c ON c.category_name = '软件研发'
  SET s.category_id = c.id
WHERE s.tag_name = 'Spring Boot';
