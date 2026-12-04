package com.jLu.service;

import com.jLu.exception.BusinessValidationException;
import com.jLu.mapper.SysUserMapper;
import com.jLu.service.support.AuditRecorder;
import com.jLu.service.support.AuditRecorder.AuditRecord;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AdminUserService — 管理员后台用户管理
 * Implements: [REQ-03] — tasks.md T052
 * ArchUnit: Controller → AdminUserService → SysUserMapper
 */
@Service
public class AdminUserService {

    private final SysUserMapper userMapper;
    private final AuditRecorder auditRecorder;

    public AdminUserService(SysUserMapper userMapper, AuditRecorder auditRecorder) {
        this.userMapper = userMapper;
        this.auditRecorder = auditRecorder;
    }

    /** 分页查询用户列表 */
    public Map<String, Object> listUsers(Integer status, int page, int size) {
        int offset = (page - 1) * size;
        List<Map<String, Object>> items = userMapper.findPage(status, offset, size);
        int total = userMapper.countTotal();

        Map<String, Object> result = new HashMap<>();
        result.put("items", items);
        result.put("total", total);
        result.put("page", page);
        result.put("size", size);
        return result;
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
