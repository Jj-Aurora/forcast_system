// Implements: [ARCH-ADR-02] 路由表（tasks.md T201/T302，来源 plan.md#3.1 页面与前端架构）
// plan.md#3.1 路由表 11 个页面模块；路由名/路径与 plan.md#3.1 逐一对应，组件指向 Phase 5 实际页面。
// 原型角色可见性（PD-08「角色可见性由授权控制」）：meta.roles 依据 spec.md#用户与角色 职责表与
// prototype-brief.md SCR 进入条件标注各页授权角色；越权访问由 guards.ts 拒绝（STATE-03）。
import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router';
import { registerAuthGuards } from './guards';
import type { Role } from '../services/authClient';
import LoginView from '../views/LoginView.vue';
import DashboardView from '../views/dashboard/DashboardView.vue';
import ImportUploadView from '../views/imports/ImportUploadView.vue';
import ImportDetailView from '../views/ImportDetailView.vue';
import AnalysisView from '../views/analysis/AnalysisView.vue';
import CourseMatchingView from '../views/analysis/CourseMatchingView.vue';
import TagAdminView from '../views/skills/TagAdminView.vue';
import TargetEnterpriseView from '../views/enterprises/TargetEnterpriseView.vue';
import CurriculumView from '../views/curricula/CurriculumView.vue';
import AdjustmentView from '../views/adjustments/AdjustmentView.vue';
import CourseUpdateView from '../views/course-updates/CourseUpdateView.vue';
import AuditView from '../views/audit/AuditView.vue';
import AdminView from '../views/admin/AdminView.vue';
// 报告与成果 [差异裁决⑥ REQ-09]：整页复刻墨刀原型 reports.html 内容区
import ReportsView from '../views/reports/ReportsView.vue';

/** 授权角色集合（spec.md#用户与角色；缩写便于路由表引用） */
const BUSINESS_ROLES: Role[] = ['TEACHER', 'PROGRAM_DIRECTOR', 'DATA_ANALYST'];

const routes: RouteRecordRaw[] = [
  // 登录 [plan.md#3.1]
  { path: '/login', name: 'login', component: LoginView },
  // 产业数据看板 [plan.md#3.1]
  { path: '/dashboard', name: 'dashboard', component: DashboardView, meta: { roles: BUSINESS_ROLES } },
  // 数据导入与分析 [plan.md#3.1]
  { path: '/imports', name: 'imports', component: ImportUploadView, meta: { roles: ['DATA_ANALYST'] } },
  { path: '/imports/:id', name: 'importDetail', component: ImportDetailView, meta: { roles: ['DATA_ANALYST'] } },
  // 多维查询与报告 [plan.md#3.1]
  { path: '/analysis/jobs', name: 'analysisJobs', component: AnalysisView, meta: { roles: BUSINESS_ROLES } },
  { path: '/analysis/reports', name: 'analysisReports', component: AnalysisView, meta: { roles: BUSINESS_ROLES } },
  // 课程匹配分析（SCR-12，prototype-plan.md §4.1；REQ-27/AC-35）
  {
    path: '/analysis/course-matching',
    name: 'courseMatching',
    component: CourseMatchingView,
    meta: { roles: BUSINESS_ROLES },
  },
  // 标签治理 [plan.md#3.1]
  { path: '/skills/tags', name: 'skillTags', component: TagAdminView, meta: { roles: ['DATA_ANALYST'] } },
  // 目标企业清单 [plan.md#3.1]
  {
    path: '/enterprises/targets',
    name: 'targetEnterprises',
    component: TargetEnterpriseView,
    meta: { roles: ['DATA_ANALYST'] },
  },
  // 课程维护 [plan.md#3.1]
  { path: '/curricula', name: 'curricula', component: CurriculumView, meta: { roles: ['TEACHER'] } },
  { path: '/courses/:id', name: 'courseDetail', component: CurriculumView, meta: { roles: ['TEACHER'] } },
  // 专业调整 [plan.md#3.1]
  { path: '/adjustments', name: 'adjustments', component: AdjustmentView, meta: { roles: ['PROGRAM_DIRECTOR'] } },
  // 课程更新审批 [plan.md#3.1]
  {
    path: '/course-updates',
    name: 'courseUpdates',
    component: CourseUpdateView,
    meta: { roles: ['TEACHER', 'PROGRAM_DIRECTOR'] },
  },
  // 报告与成果 [差异裁决⑥ REQ-09]（墨刀原型 reports.html 整页复刻；与 App.vue reports 导航项对齐）
  { path: '/reports', name: 'reports', component: ReportsView, meta: { roles: BUSINESS_ROLES } },
  // 审计 [plan.md#3.1]
  { path: '/audit/logs', name: 'auditLogs', component: AuditView, meta: { roles: ['AUDITOR'] } },
  // 系统管理 [plan.md#3.1]
  { path: '/admin/:pathMatch(.*)*', name: 'admin', component: AdminView, meta: { roles: ['SYSTEM_ADMIN'] } },
];

const router = createRouter({
  history: createWebHistory(),
  routes,
});

// Implements: [REQ-01] [AC-01] [AC-02] 路由守卫未登录拦截（tasks.md T205，plan.md#3.1）
registerAuthGuards(router);

export default router;
