// 原型 Mock 数据层装配（prototype-plan.md PD-05/PD-06）：注册全部域 Mock 路由并启用 Mock 传输。
// 演示数据集 DD-01~10 分布在 handlers/* 与 data/* 内，全部虚构，刷新即重置。
import { enableMockApi, registerMockRoutes } from './mockApi';
import { authMockRoutes } from './handlers/authMock';
import { dashboardMockRoutes } from './handlers/dashboardMock';
import { analysisMockRoutes } from './handlers/analysisMock';
import { importMockRoutes } from './handlers/importMock';
import { tagMockRoutes } from './handlers/tagMock';
import { enterpriseMockRoutes } from './handlers/enterpriseMock';
import { curriculumMockRoutes } from './handlers/curriculumMock';
import { courseUpdateMockRoutes } from './handlers/courseUpdateMock';
import { adjustmentMockRoutes } from './handlers/adjustmentMock';
import { adminMockRoutes } from './handlers/adminMock';
import { auditMockRoutes } from './handlers/auditMock';

export { demoFailures, DEMO_ACCOUNTS, MOCK_AI_DELAY_MS, MOCK_DELAY_MS } from './mockApi';
export type { DemoFailureKey } from './mockApi';

export function enablePrototypeMock(): void {
  registerMockRoutes(
    ...authMockRoutes,
    ...dashboardMockRoutes,
    ...analysisMockRoutes,
    ...importMockRoutes,
    ...tagMockRoutes,
    ...enterpriseMockRoutes,
    ...curriculumMockRoutes,
    ...courseUpdateMockRoutes,
    ...adjustmentMockRoutes,
    ...adminMockRoutes,
    ...auditMockRoutes,
  );
  enableMockApi();
}
