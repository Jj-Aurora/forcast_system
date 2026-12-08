// DD-08 目标企业清单演示数据（prototype-plan.md §6.1 DD-08 清单部分、§6.2 Mock 边界）。
// 全部虚构，内存态共享（handlers/enterpriseMock.ts 与并行分析域共享消费），刷新即重置（PD-05）。
// 软数智云归属三态演示（STATE-26 / INV-04）：1=是 / 0=否 / null=未判定，AI 自动判定不可人工修正。
import type { TargetEnterpriseView } from '../../services/targetEnterpriseClient';

export const targetEnterprises: TargetEnterpriseView[] = [
  {
    id: '1',
    enterpriseName: '星河智联科技有限公司',
    source: 'MANUAL',
    status: 'ACTIVE',
    createdBy: 'demo-analyst',
    softDataIntelCloud: 1,
    version: 'v1',
    createdAt: '2026-12-01T09:30:00',
    updatedAt: '2026-12-01T09:30:00',
  },
  {
    id: '2',
    enterpriseName: '长风数据服务有限公司',
    source: 'IMPORT',
    status: 'ACTIVE',
    createdBy: 'demo-analyst',
    softDataIntelCloud: 0,
    version: 'v1',
    createdAt: '2026-12-01T09:40:00',
    updatedAt: '2026-12-01T09:40:00',
  },
  {
    id: '3',
    enterpriseName: '云图智造信息技术有限公司',
    source: 'MANUAL',
    status: 'ACTIVE',
    createdBy: 'demo-analyst',
    softDataIntelCloud: null,
    version: 'v1',
    createdAt: '2026-12-02T10:15:00',
    updatedAt: '2026-12-02T10:15:00',
  },
  {
    id: '4',
    enterpriseName: '瀚海软件工程股份有限公司',
    source: 'IMPORT',
    status: 'ACTIVE',
    createdBy: 'demo-analyst',
    softDataIntelCloud: 1,
    version: 'v1',
    createdAt: '2026-12-02T11:05:00',
    updatedAt: '2026-12-02T11:05:00',
  },
];
