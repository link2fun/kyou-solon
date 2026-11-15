package com.github.link2fun.system.modular.logicdelete;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.solon.annotation.Db;
import com.github.link2fun.KyouApp;
import com.github.link2fun.framework.auth.DataScopeRowGuard;
import com.github.link2fun.support.constant.LogicDeleteConstants;
import com.github.link2fun.support.context.action.ActionContext;
import com.github.link2fun.support.core.domain.dto.RoleDTO;
import com.github.link2fun.support.core.domain.dto.SysDeptDTO;
import com.github.link2fun.support.core.domain.dto.SysUserDTO;
import com.github.link2fun.support.core.domain.entity.SysDept;
import com.github.link2fun.support.core.domain.entity.SysRole;
import com.github.link2fun.support.core.domain.entity.SysRoleDept;
import com.github.link2fun.support.core.domain.entity.SysUser;
import com.github.link2fun.support.core.domain.entity.proxy.SysUserProxy;
import com.github.link2fun.support.core.domain.model.SessionUser;
import com.github.link2fun.support.core.page.Page;
import com.github.link2fun.support.easyquery.DataScope;
import com.github.link2fun.support.exception.ServiceException;
import com.github.link2fun.system.modular.dept.model.req.SysDeptModifyReq;
import com.github.link2fun.system.modular.dept.model.req.SysDeptSearchReq;
import com.github.link2fun.system.modular.dept.service.ISystemDeptService;
import com.github.link2fun.system.modular.role.model.dto.SysRoleDetailDTO;
import com.github.link2fun.system.modular.role.model.dto.SysRoleListDTO;
import com.github.link2fun.system.modular.role.model.req.SysRoleAddReq;
import com.github.link2fun.system.modular.role.model.req.SysRoleSearchReq;
import com.github.link2fun.system.modular.role.service.ISystemRoleService;
import com.github.link2fun.system.modular.user.model.req.SysUserChangeStatusReq;
import com.github.link2fun.system.modular.user.model.req.SysUserReq;
import com.github.link2fun.system.modular.user.model.req.SysUserResetPwdReq;
import com.github.link2fun.system.modular.user.service.ISystemUserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.noear.solon.annotation.Import;
import org.noear.solon.annotation.Inject;
import org.noear.solon.test.SolonJUnit5Extension;
import org.noear.solon.test.SolonTest;
import org.noear.solon.test.annotation.Rollback;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * del_flag 逻辑删除策略的接线测试: 删后读不到、行仍在, 以及数据范围对已删行的口径
 */
@Import(profiles = "classpath:app-test.yml", scanPackages = "com.github.link2fun")
@SolonTest(value = KyouApp.class)
@ExtendWith(SolonJUnit5Extension.class)
public class LogicDeleteSqlIT {

  /** 种子数据里的超管用户 ID */
  private static final long SUPER_ADMIN_ID = 1L;
  /** 种子数据里的超管部门 ID */
  private static final long SUPER_ADMIN_DEPT_ID = 103L;
  /** 种子数据里的普通用户 ry 与所属部门 */
  private static final long ORDINARY_USER_ID = 2L;
  private static final long ORDINARY_USER_DEPT_ID = 105L;
  /** 种子数据里自定义数据范围的角色 ID, sys_role_dept 挂 100/101/105 */
  private static final long CUSTOM_SCOPE_ROLE_ID = 2L;
  /** 合成用户 ID, 只参与判定 */
  private static final long USER_ID = 100L;
  private static final long DEPT_ID = 103L;
  /** 长沙分公司下无子部门、无用户的叶子部门 */
  private static final long LEAF_DEPT_ID = 108L;

  @Db
  private EasyEntityQuery entityQuery;

  @Inject
  private ISystemUserService userService;

  @Inject
  private ISystemRoleService roleService;

  @Inject
  private ISystemDeptService deptService;

  @Inject
  private DataScopeRowGuard rowGuard;

  @Test
  @Rollback
  @DisplayName("用户软删: 查询与按名点查都读不到, 关掉逻辑删除后行仍在且 del_flag=2")
  public void deletedUserIsInvisibleAndRowRemains() {
    // 用户删除服务会清测试库缺失的 sys_user_group, 这里直接走 deletable 验证策略
    assertEquals(1, entityQuery.deletable(SysUser.class)
      .where(user -> user.userId().eq(ORDINARY_USER_ID))
      .executeRows());

    assertNull(entityQuery.queryable(SysUser.class).whereById(ORDINARY_USER_ID).singleOrNull());
    assertNull(userService.selectUserByUserName("ry"));

    final SysUser raw = entityQuery.queryable(SysUser.class)
      .whereById(ORDINARY_USER_ID)
      .useLogicDelete(false)
      .singleOrNull();
    assertNotNull(raw, "软删不删行");
    assertEquals(LogicDeleteConstants.DELETED, raw.getDelFlag());
  }

  @Test
  @Rollback
  @DisplayName("部门软删: service 删除后列表与详情都读不到, 行仍在且 del_flag=2")
  public void deletedDeptIsInvisibleAndRowRemains() {
    assertTrue(deptService.deleteDeptById(superAdmin(), LEAF_DEPT_ID));

    assertNull(deptService.selectDeptDetail(superAdmin(), LEAF_DEPT_ID));
    assertTrue(deptService.selectDeptList(superAdmin(), new SysDeptSearchReq(), SysDeptDTO.class)
      .stream().noneMatch(dept -> LEAF_DEPT_ID == dept.getDeptId()));

    final SysDept raw = entityQuery.queryable(SysDept.class)
      .whereById(LEAF_DEPT_ID)
      .useLogicDelete(false)
      .singleOrNull();
    assertNotNull(raw, "软删不删行");
    assertEquals(LogicDeleteConstants.DELETED, raw.getDelFlag());
  }

  @Test
  @Rollback
  @DisplayName("left join 部门: 部门被软删时 ON 条件过滤掉它, 用户行仍返回")
  public void deletedDeptDropsFromJoinButKeepsUserRow() {
    entityQuery.updatable(SysDept.class)
      .setColumns(dept -> dept.delFlag().set(LogicDeleteConstants.DELETED))
      .where(dept -> dept.deptId().eq(ORDINARY_USER_DEPT_ID))
      .executeRows();

    final SysUserDTO user = entityQuery.queryable(SysUser.class)
      .where(u -> u.userId().eq(ORDINARY_USER_ID))
      .include(SysUserProxy::dept)
      .selectAutoInclude(SysUserDTO.class)
      .singleNotNull();

    assertNull(user.getDept(), "已删部门不应出现在 left join 结果里");
  }

  @Test
  @Rollback
  @DisplayName("部门软删: sys_role_dept 指向它的行一并解绑, 角色详情不再出现该部门")
  public void deletedDeptUnlinksRoleDeptRows() {
    final SysRoleDept relation = new SysRoleDept();
    relation.setRoleId(CUSTOM_SCOPE_ROLE_ID);
    relation.setDeptId(LEAF_DEPT_ID);
    assertEquals(1, entityQuery.insertable(relation).executeRows());

    assertTrue(deptService.deleteDeptById(superAdmin(), LEAF_DEPT_ID));

    assertEquals(0L, entityQuery.queryable(SysRoleDept.class)
      .where(roleDept -> roleDept.deptId().eq(LEAF_DEPT_ID))
      .count(), "已删部门的角色关联行应被解绑");

    final SysRoleDetailDTO role = roleService.selectRoleById(CUSTOM_SCOPE_ROLE_ID, SysRoleDetailDTO.class);
    assertNotNull(role);
    assertTrue(role.getRoleDeptList().stream().noneMatch(dept -> Long.valueOf(LEAF_DEPT_ID).equals(dept.getDeptId())),
      "角色详情不应再带出已删部门");
  }

  @Test
  @Rollback
  @DisplayName("部门下只剩停用用户时也不能删除")
  public void disabledUserStillBlocksDeptDeletion() {
    entityQuery.updatable(SysUser.class)
      .setColumns(user -> user.status().set("1"))
      .where(user -> user.userId().eq(ORDINARY_USER_ID))
      .executeRows();

    final ServiceException error = assertThrows(ServiceException.class,
      () -> deptService.deleteDeptById(superAdmin(), ORDINARY_USER_DEPT_ID));
    assertEquals("部门存在用户,不允许删除", error.getMessage());
    assertNotNull(deptService.selectDeptDetail(superAdmin(), ORDINARY_USER_DEPT_ID), "部门应仍然存在");
  }

  @Test
  @Rollback
  @DisplayName("角色软删: 删除后列表与点查读不到, 行仍在且 del_flag=2")
  public void deletedRoleIsInvisibleAndRowRemains() {
    assertEquals(1, roleService.insertRole(roleAddReq("逻辑删除测试角色", "logicdelete:test")));
    final SysRole created = roleService.selectRoleByRoleKey("logicdelete:test");
    assertNotNull(created);
    final Long roleId = created.getRoleId();

    roleService.deleteRoleByIds(superAdmin(), List.of(roleId));

    assertNull(roleService.selectRoleById(roleId, SysRoleListDTO.class));
    assertTrue(roleService.selectRoleList(superAdmin(), Page.ofAll(), new SysRoleSearchReq(), SysRoleListDTO.class)
      .getRecords().stream().noneMatch(role -> roleId.equals(role.getRoleId())));

    final SysRole raw = entityQuery.queryable(SysRole.class)
      .whereById(roleId)
      .useLogicDelete(false)
      .singleOrNull();
    assertNotNull(raw, "软删不删行");
    assertEquals(LogicDeleteConstants.DELETED, raw.getDelFlag());
  }

  @Test
  @Rollback
  @DisplayName("自定义数据范围: 白名单里的部门被软删后不再进入可见集")
  public void customScopeWhitelistExcludesDeletedDept() {
    entityQuery.updatable(SysDept.class)
      .setColumns(dept -> dept.delFlag().set(LogicDeleteConstants.DELETED))
      .where(dept -> dept.deptId().eq(ORDINARY_USER_DEPT_ID))
      .executeRows();

    final DataScope dataScope = DataScope.of(entityQuery, customScopeContext());
    assertEquals(Set.of(100L, 101L), dataScope.deptScope().visibleDeptIds());
  }

  @Test
  @Rollback
  @DisplayName("本部门及以下: 子树里被软删的部门不再进入可见集")
  public void subtreeExcludesDeletedDept() {
    entityQuery.updatable(SysDept.class)
      .setColumns(dept -> dept.delFlag().set(LogicDeleteConstants.DELETED))
      .where(dept -> dept.deptId().eq(106L))
      .executeRows();

    final DataScope dataScope = DataScope.of(entityQuery, List.of(role(999L, "4")), USER_ID, 101L);
    assertEquals(Set.of(101L, 103L, 104L, 105L, 107L), dataScope.deptScope().visibleDeptIds());
  }

  @Test
  @Rollback
  @DisplayName("角色可见性: 只关联了已删用户的角色对普通操作者不可见")
  public void roleVisibilityIgnoresDeletedUsers() {
    final Long userId = userService.insertUser(userAddReq());
    assertEquals(1, roleService.insertRole(roleAddReq("逻辑删除可见性角色", "logicdelete:visibility")));
    final SysRole role = roleService.selectRoleByRoleKey("logicdelete:visibility");
    assertNotNull(role);
    userService.assignRoles(superAdmin(), userId, List.of(role.getRoleId()));

    assertDoesNotThrow(() -> rowGuard.assertRoleVisible(ordinary(), role.getRoleId()),
      "用户未删时, 角色在普通操作者的数据范围内");

    // 绕过 service 的关联清理, 只把用户置为已删, sys_user_role 行仍在
    entityQuery.updatable(SysUser.class)
      .setColumns(user -> user.delFlag().set(LogicDeleteConstants.DELETED))
      .where(user -> user.userId().eq(userId))
      .executeRows();

    assertThrows(ServiceException.class, () -> rowGuard.assertRoleVisible(ordinary(), role.getRoleId()));
  }

  @Test
  @Rollback
  @DisplayName("已删用户不可改: 状态/密码写入落空, 编辑给出业务异常")
  public void deletedUserWritesAffectNothing() {
    entityQuery.deletable(SysUser.class)
      .where(user -> user.userId().eq(ORDINARY_USER_ID))
      .executeRows();

    assertEquals(0, userService.updateUserStatus(superAdmin(), userStatusReq(ORDINARY_USER_ID, "1")));
    assertEquals(0, userService.resetPwd(superAdmin(), userResetPwdReq(ORDINARY_USER_ID)));

    final ServiceException error = assertThrows(ServiceException.class,
      () -> userService.updateUser(superAdmin(), userUpdateReq(ORDINARY_USER_ID, "ry")));
    assertEquals("用户不存在或已删除", error.getMessage());
  }

  @Test
  @Rollback
  @DisplayName("已删部门不可改: 详情为 null, 更新落空, 重复删除返回 false")
  public void deletedDeptWritesAffectNothing() {
    entityQuery.updatable(SysDept.class)
      .setColumns(dept -> dept.delFlag().set(LogicDeleteConstants.DELETED))
      .where(dept -> dept.deptId().eq(LEAF_DEPT_ID))
      .executeRows();

    assertNull(deptService.selectDeptDetail(superAdmin(), LEAF_DEPT_ID));
    assertEquals(0, deptService.updateDept(superAdmin(), deptModifyReq(LEAF_DEPT_ID, "已删部门更新测试")));
    assertFalse(deptService.deleteDeptById(superAdmin(), LEAF_DEPT_ID));
  }

  private static ActionContext superAdmin() {
    return contextOf(SUPER_ADMIN_ID, SUPER_ADMIN_DEPT_ID, 1L, "1");
  }

  private static ActionContext ordinary() {
    return contextOf(ORDINARY_USER_ID, ORDINARY_USER_DEPT_ID, CUSTOM_SCOPE_ROLE_ID, "2");
  }

  private static ActionContext customScopeContext() {
    return contextOf(USER_ID, DEPT_ID, CUSTOM_SCOPE_ROLE_ID, "2");
  }

  private static ActionContext contextOf(final long userId, final long deptId, final long roleId, final String dataScope) {
    final SysUserDTO user = new SysUserDTO();
    user.setUserId(userId);
    user.setDeptId(deptId);
    user.setRoles(List.of(role(roleId, dataScope)));

    final SessionUser sessionUser = new SessionUser();
    sessionUser.setUserId(userId);
    sessionUser.setDeptId(deptId);
    sessionUser.setUser(user);

    return ActionContext.builder().withUserId(userId).withDeptId(deptId).withSessionUser(sessionUser).build();
  }

  private static RoleDTO role(final Long roleId, final String dataScope) {
    final RoleDTO role = new RoleDTO();
    role.setRoleId(roleId);
    role.setDataScope(dataScope);
    return role;
  }

  private static SysUserReq.AddReq userAddReq() {
    final SysUserReq.AddReq req = new SysUserReq.AddReq();
    req.setDeptId(ORDINARY_USER_DEPT_ID);
    req.setUserName("logicdeluser");
    req.setNickName("logicdeluser");
    req.setPassword("test123");
    req.setPostIds(List.of());
    req.setRoleIds(List.of());
    return req;
  }

  private static SysUserChangeStatusReq userStatusReq(final Long userId, final String status) {
    final SysUserChangeStatusReq req = new SysUserChangeStatusReq();
    req.setUserId(userId);
    req.setStatus(status);
    return req;
  }

  private static SysUserResetPwdReq userResetPwdReq(final Long userId) {
    final SysUserResetPwdReq req = new SysUserResetPwdReq();
    req.setUserId(userId);
    req.setPassword("reset123");
    return req;
  }

  private static SysUserReq.UpdateReq userUpdateReq(final Long userId, final String userName) {
    final SysUserReq.UpdateReq req = new SysUserReq.UpdateReq();
    req.setUserId(userId);
    req.setUserName(userName);
    req.setDeptId(ORDINARY_USER_DEPT_ID);
    req.setStatus("0");
    return req;
  }

  private static SysDeptModifyReq deptModifyReq(final Long deptId, final String deptName) {
    final SysDeptModifyReq req = new SysDeptModifyReq();
    req.setDeptId(deptId);
    req.setParentId(102L);
    req.setDeptName(deptName);
    req.setOrderNum(1);
    req.setStatus("0");
    return req;
  }

  private static SysRoleAddReq roleAddReq(final String roleName, final String roleKey) {
    final SysRoleAddReq req = new SysRoleAddReq();
    req.setRoleName(roleName);
    req.setRoleKey(roleKey);
    req.setRoleSort(99);
    req.setDataScope("1");
    req.setStatus("0");
    req.setMenuIds(List.of());
    return req;
  }
}
