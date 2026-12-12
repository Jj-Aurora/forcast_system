package com.jLu.service;

import com.jLu.entity.RoleCode;
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.SysRoleMapper;
import com.jLu.mapper.SysUserMapper;
import com.jLu.service.support.AuditRecorder;
import com.jLu.service.support.AuditRecorder.AuditRecord;
import com.jLu.service.support.BCryptPasswordHasher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * AdminUserService — 管理员后台用户管理
 * Implements: [REQ-03] — tasks.md T052
 * Implements: [REQ-03][AC-04] tasks.md T406-⑦ — plan.md#3.3 POST /admin/users、PUT /admin/users/{id}
 * （新建用户 400/401/403/409；修改用户及固定角色分配：用户资料、角色、版本→用户详情，400/403/404/409）
 * ArchUnit: Controller → AdminUserService → SysUserMapper
 */
@Service
public class AdminUserService {

    private final SysUserMapper userMapper;
    private final SysRoleMapper roleMapper;
    private final BCryptPasswordHasher passwordHasher;
    private final AuditRecorder auditRecorder;

    public AdminUserService(SysUserMapper userMapper, SysRoleMapper roleMapper,
                            BCryptPasswordHasher passwordHasher, AuditRecorder auditRecorder) {
        this.userMapper = userMapper;
        this.roleMapper = roleMapper;
        this.passwordHasher = passwordHasher;
        this.auditRecorder = auditRecorder;
    }

    /** 分页查询用户列表 */
    public Map<String, Object> listUsers(Integer status, int page, int size) {
        int offset = (page - 1) * size;
        List<Map<String, Object>> rows = userMapper.findPage(status, offset, size);
        int total = userMapper.countTotal();

        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            items.add(userView(row));
        }

        Map<String, Object> result = new HashMap<>();
        result.put("items", items);
        result.put("total", total);
        result.put("page", page);
        result.put("size", size);
        return result;
    }

    /**
     * 新建用户（plan.md#3.3 POST /admin/users：用户资料、固定角色分配 → 用户详情）。
     * Implements: [REQ-03][AC-04] — 角色分配仅限六类固定角色（plan.md#3.5 Role 词表）；
     * 用户名重复显式 409（StateConflictException）。
     * <p>
     * T406-⑦ 自裁（口令供给）：plan.md#3.3 请求=用户资料、无口令字段，plan.md#1.5"账号由管理员维护、
     * 无注册/找回密码"未定义口令供给；此处以随机口令哈希满足 password_hash NOT NULL 且不赋可用凭据，
     * 口令供给待人类裁决（CONTRACT-CHECK 第 2 批遗留）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> createUser(String username, List<String> roles, Long operatorId) {
        String name = requireUsername(username);
        List<RoleCode> roleCodes = requireRoles(roles);
        if (userMapper.countByUsername(name) > 0) {
            throw new StateConflictException("用户名已存在：" + name);
        }
        Map<String, Object> insertParams = new HashMap<>();
        insertParams.put("username", name);
        insertParams.put("passwordHash", passwordHasher.hash(UUID.randomUUID().toString()));
        userMapper.insert(insertParams);
        Object generatedId = insertParams.get("id");
        if (!(generatedId instanceof Number)) {
            throw new IllegalStateException("sys_user insert 未回填自增 id：" + name);
        }
        long userId = ((Number) generatedId).longValue();
        replaceRoles(userId, roleCodes);
        audit("USER_CREATE", userId, name, operatorId);
        return userDetail(userId);
    }

    /**
     * 修改用户及固定角色分配（plan.md#3.3 PUT /admin/users/{id}：用户资料、角色、版本 → 用户详情）。
     * Implements: [REQ-03] — 版本防覆盖：版本不符显式 409，不覆盖；用户不存在 404。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateUser(Long userId, String username, List<String> roles,
                                          Long expectedVersion, Long operatorId) {
        if (userId == null) {
            throw new BusinessValidationException("userId 不可为空");
        }
        if (expectedVersion == null) {
            throw new BusinessValidationException("version 不可为空（plan.md#3.3 修改用户：用户资料、角色、版本）");
        }
        String name = requireUsername(username);
        List<RoleCode> roleCodes = requireRoles(roles);
        Map<String, Object> row = userMapper.findById(userId);
        if (row == null) {
            throw new ResourceNotFoundException("用户不存在：" + userId);
        }
        if (!name.equals(row.get("username")) && userMapper.countByUsername(name) > 0) {
            throw new StateConflictException("用户名已存在：" + name);
        }
        if (userMapper.updateUserVersioned(userId, name, expectedVersion) == 0) {
            throw new StateConflictException("用户并发更新冲突（版本不匹配）：" + userId);
        }
        replaceRoles(userId, roleCodes);
        audit("USER_UPDATE", userId, name, operatorId);
        return userDetail(userId);
    }

    // ===== T406-⑦ 校验与角色分配 =====

    private static String requireUsername(String username) {
        if (username == null || username.trim().isEmpty()) {
            throw new BusinessValidationException("username 不可为空");
        }
        return username.trim();
    }

    /** 固定角色分配仅限六类（plan.md#3.5 Role 词表逐字）：空/词表外/重复均显式 400 */
    private static List<RoleCode> requireRoles(List<String> roles) {
        if (roles == null || roles.isEmpty()) {
            throw new BusinessValidationException("roles 不可为空");
        }
        List<RoleCode> codes = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String role : roles) {
            if (role == null || !seen.add(role)) {
                throw new BusinessValidationException("角色重复或为空：" + role);
            }
            RoleCode code;
            try {
                code = RoleCode.valueOf(role);
            } catch (IllegalArgumentException e) {
                throw new BusinessValidationException("角色仅限六类固定角色：" + role);
            }
            codes.add(code);
        }
        return codes;
    }

    /** 整体替换用户角色分配；角色种子缺失显式失败（不静默跳过，失败显式原则） */
    private void replaceRoles(long userId, List<RoleCode> roleCodes) {
        roleMapper.deleteUserRoles(userId);
        for (RoleCode role : roleCodes) {
            Long roleId = roleMapper.findRoleIdByCode(role.getCode());
            if (roleId == null) {
                throw new IllegalStateException("角色未初始化（sys_role 种子缺失）：" + role.getCode());
            }
            roleMapper.insertUserRole(userId, roleId);
        }
    }

    private Map<String, Object> userDetail(long userId) {
        Map<String, Object> row = userMapper.findById(userId);
        if (row == null) {
            throw new IllegalStateException("用户刚写入即不可读取：" + userId);
        }
        return userView(row);
    }

    /** 用户详情（plan.md#3.3：用户资料、角色、版本；T406-② ID/时间戳 String 序列化） */
    private Map<String, Object> userView(Map<String, Object> row) {
        Map<String, Object> view = publicUserView(row);
        view.put("roles", roleMapper.findRoleCodesByUserId(((Number) row.get("id")).longValue()));
        return view;
    }

    private void audit(String action, long userId, String username, Long operatorId) {
        auditRecorder.record(AuditRecord.builder()
                .operationType(action)
                .targetType("USER")
                .targetId(String.valueOf(userId))
                .actor(String.valueOf(operatorId != null ? operatorId : 0L))
                .scope("GLOBAL")
                .detail("{\"username\":\"" + username + "\"}")
                .timestamp(Instant.now())
                .result("SUCCESS")
                .build());
    }

    /** T406-②：ID/时间戳 String 序列化（plan.md#3.5 DTO id:string、plan.md#3.7 类型契约），禁止 ID/时间戳数字序列化。 */
    private static Map<String, Object> publicUserView(Map<String, Object> row) {
        Map<String, Object> view = new HashMap<>(row);
        view.put("id", String.valueOf(row.get("id")));
        Object createdAt = row.get("created_at");
        if (createdAt instanceof LocalDateTime) {
            view.put("created_at", DateTimeFormatter.ISO_LOCAL_DATE_TIME.format((LocalDateTime) createdAt));
        } else if (createdAt instanceof java.sql.Timestamp) {
            view.put("created_at",
                DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(((java.sql.Timestamp) createdAt).toLocalDateTime()));
        } else if (createdAt != null) {
            view.put("created_at", String.valueOf(createdAt));
        }
        return view;
    }

    /** 更新用户状态（启用=1 / 停用=0），操作人写审计 */
    public void updateStatus(Long userId, int newStatus, Long operatorId) {
        if (userId == null) throw new BusinessValidationException("userId 不可为空");
        if (newStatus != 0 && newStatus != 1) throw new BusinessValidationException("status 必须是 0 或 1");

        int updated = userMapper.updateStatus(userId, newStatus);
        if (updated == 0) {
            throw new BusinessValidationException("用户不存在：" + userId);
        }

        auditRecorder.record(AuditRecord.builder()
                .operationType(newStatus == 1 ? "USER_ENABLE" : "USER_DISABLE")
                .targetType("USER")
                .targetId(String.valueOf(userId))
                .actor(String.valueOf(operatorId != null ? operatorId : 0L))
                .scope("GLOBAL")
                .detail("{\"newStatus\":" + newStatus + "}")
                .timestamp(Instant.now())
                .result("SUCCESS")
                .build());
    }
}
