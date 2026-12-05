package com.jLu.service;

// Implements: [REQ-01] [AC-02] tasks.md T406-② — plan.md#3.5 DTO id:string、plan.md#3.7 类型契约
// ID/时间戳 String 序列化：对外 DTO 不得出现 ID/时间戳数字序列化
// Implements: [REQ-03][AC-04] tasks.md T406-⑦ — 用户与角色维护（POST /admin/users、PUT /admin/users/{id}）
import com.jLu.exception.BusinessValidationException;
import com.jLu.exception.ResourceNotFoundException;
import com.jLu.exception.StateConflictException;
import com.jLu.mapper.SysRoleMapper;
import com.jLu.mapper.SysUserMapper;
import com.jLu.service.support.AuditRecorder;
import com.jLu.service.support.BCryptPasswordHasher;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminUserServiceTest {

    @Test
    void listUsers_serializesIdAndTimestampAsString() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        AuditRecorder auditRecorder = mock(AuditRecorder.class);
        AdminUserService service = new AdminUserService(userMapper, mock(SysRoleMapper.class),
                mock(BCryptPasswordHasher.class), auditRecorder);

        Map<String, Object> row = new HashMap<>();
        row.put("id", 42L);
        row.put("username", "alice");
        row.put("status", 1);
        row.put("created_at", LocalDateTime.of(2026, 12, 3, 10, 0, 0));
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row);
        when(userMapper.findPage(null, 0, 20)).thenReturn(rows);
        when(userMapper.countTotal()).thenReturn(1);

        Map<String, Object> page = service.listUsers(null, 1, 20);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) page.get("items");
        assertEquals("42", items.get(0).get("id"));
        assertEquals("2026-12-03T10:00:00", items.get(0).get("created_at"));
    }

    // ===== T406-⑦ 用户详情含固定角色与版本（plan.md#3.3 用户详情=用户资料、角色、版本） =====

    @Test
    void listUsers_includesRolesAndVersion() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysRoleMapper roleMapper = mock(SysRoleMapper.class);
        AdminUserService service = new AdminUserService(userMapper, roleMapper,
                mock(BCryptPasswordHasher.class), mock(AuditRecorder.class));

        Map<String, Object> row = new HashMap<>();
        row.put("id", 42L);
        row.put("username", "alice");
        row.put("version", 1);
        when(userMapper.findPage(null, 0, 20)).thenReturn(Arrays.asList(row));
        when(userMapper.countTotal()).thenReturn(1);
        when(roleMapper.findRoleCodesByUserId(42L)).thenReturn(Arrays.asList("TEACHER"));

        Map<String, Object> page = service.listUsers(null, 1, 20);

        @SuppressWarnings("unchecked")
        Map<String, Object> item = ((List<Map<String, Object>>) page.get("items")).get(0);
        assertEquals(Arrays.asList("TEACHER"), item.get("roles"));
        assertEquals(1, item.get("version"));
    }

    // ===== T406-⑦ POST /admin/users =====

    @Test
    void createUser_success_returnsDetailWithStringIdRolesVersion() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysRoleMapper roleMapper = mock(SysRoleMapper.class);
        BCryptPasswordHasher hasher = mock(BCryptPasswordHasher.class);
        AdminUserService service = new AdminUserService(userMapper, roleMapper, hasher, mock(AuditRecorder.class));

        when(userMapper.countByUsername("alice")).thenReturn(0);
        when(hasher.hash(anyString())).thenReturn("$2a$10$placeholder");
        when(roleMapper.findRoleIdByCode("TEACHER")).thenReturn(10L);
        doAnswer(doAnswerSetId(42L)).when(userMapper).insert(eq("alice"), eq("$2a$10$placeholder"), any());
        Map<String, Object> row = new HashMap<>();
        row.put("id", 42L);
        row.put("username", "alice");
        row.put("version", 1);
        when(userMapper.findById(42L)).thenReturn(row);
        when(roleMapper.findRoleCodesByUserId(42L)).thenReturn(Arrays.asList("TEACHER"));

        Map<String, Object> view = service.createUser("alice", Arrays.asList("TEACHER"), 7L);

        assertEquals("42", view.get("id"));
        assertEquals(Arrays.asList("TEACHER"), view.get("roles"));
        assertEquals(1, view.get("version"));
        verify(roleMapper).deleteUserRoles(42L);
        verify(roleMapper).insertUserRole(42L, 10L);
    }

    @Test
    void createUser_roleOutOfVocabulary_throwsValidation() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        AdminUserService service = new AdminUserService(userMapper, mock(SysRoleMapper.class),
                mock(BCryptPasswordHasher.class), mock(AuditRecorder.class));

        assertThrows(BusinessValidationException.class,
                () -> service.createUser("alice", Arrays.asList("TALENT_ADMIN"), 7L));
        verify(userMapper, never()).insert(anyString(), anyString(), any());
    }

    @Test
    void createUser_duplicateUsername_throwsConflict() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        AdminUserService service = new AdminUserService(userMapper, mock(SysRoleMapper.class),
                mock(BCryptPasswordHasher.class), mock(AuditRecorder.class));
        when(userMapper.countByUsername("alice")).thenReturn(1);

        assertThrows(StateConflictException.class,
                () -> service.createUser("alice", Arrays.asList("TEACHER"), 7L));
        verify(userMapper, never()).insert(anyString(), anyString(), any());
    }

    // ===== T406-⑦ PUT /admin/users/{id}（版本防覆盖） =====

    @Test
    void updateUser_success_replacesRolesAndBumpsVersion() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysRoleMapper roleMapper = mock(SysRoleMapper.class);
        AdminUserService service = new AdminUserService(userMapper, roleMapper,
                mock(BCryptPasswordHasher.class), mock(AuditRecorder.class));

        Map<String, Object> before = new HashMap<>();
        before.put("id", 42L);
        before.put("username", "alice");
        before.put("version", 3);
        Map<String, Object> after = new HashMap<>();
        after.put("id", 42L);
        after.put("username", "alice");
        after.put("version", 4);
        when(userMapper.findById(42L)).thenReturn(before, after);
        when(userMapper.countByUsername("alice")).thenReturn(1);
        when(userMapper.updateUserVersioned(42L, "alice", 3L)).thenReturn(1);
        when(roleMapper.findRoleIdByCode("DATA_ANALYST")).thenReturn(11L);
        when(roleMapper.findRoleCodesByUserId(42L)).thenReturn(Arrays.asList("DATA_ANALYST"));

        Map<String, Object> view = service.updateUser(42L, "alice", Arrays.asList("DATA_ANALYST"), 3L, 7L);

        assertEquals(4, view.get("version"));
        assertEquals(Arrays.asList("DATA_ANALYST"), view.get("roles"));
        verify(roleMapper).deleteUserRoles(42L);
        verify(roleMapper).insertUserRole(42L, 11L);
    }

    @Test
    void updateUser_staleVersion_throwsConflictNoRoleRewrite() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysRoleMapper roleMapper = mock(SysRoleMapper.class);
        AdminUserService service = new AdminUserService(userMapper, roleMapper,
                mock(BCryptPasswordHasher.class), mock(AuditRecorder.class));

        Map<String, Object> row = new HashMap<>();
        row.put("id", 42L);
        row.put("username", "alice");
        row.put("version", 3);
        when(userMapper.findById(42L)).thenReturn(row);
        when(userMapper.updateUserVersioned(42L, "alice", 1L)).thenReturn(0);

        assertThrows(StateConflictException.class,
                () -> service.updateUser(42L, "alice", Arrays.asList("TEACHER"), 1L, 7L));
        verify(roleMapper, never()).deleteUserRoles(anyLong());
    }

    @Test
    void updateUser_notFound_throwsNotFound() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        AdminUserService service = new AdminUserService(userMapper, mock(SysRoleMapper.class),
                mock(BCryptPasswordHasher.class), mock(AuditRecorder.class));
        when(userMapper.findById(42L)).thenReturn(null);

        assertThrows(ResourceNotFoundException.class,
                () -> service.updateUser(42L, "alice", Arrays.asList("TEACHER"), 1L, 7L));
    }

    /** mock 手筋：insert 的 AtomicLong 占位回填自增 ID（与 AuthServiceTest 同构） */
    private static org.mockito.stubbing.Answer<Void> doAnswerSetId(long id) {
        return inv -> {
            ((java.util.concurrent.atomic.AtomicLong) inv.getArguments()[2]).set(id);
            return null;
        };
    }
}
