package com.github.link2fun.system.modular.menu.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollectionUtil;
import cn.hutool.core.text.NamingCase;
import cn.hutool.core.util.StrUtil;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.core.basic.api.select.Query;
import com.easy.query.core.enums.SQLExecuteStrategyEnum;
import com.easy.query.solon.annotation.Db;
import com.github.link2fun.framework.auth.AuthCacheInvalidator;
import com.github.link2fun.support.aggregatedelete.AggregateDeletePlan;
import com.github.link2fun.support.aggregatedelete.AggregateDeleter;
import com.github.link2fun.support.constant.Constants;
import com.github.link2fun.support.constant.UserConstants;
import com.github.link2fun.support.core.domain.TreeSelect;
import com.github.link2fun.support.core.domain.dto.SysMenuDTO;
import com.github.link2fun.support.core.domain.entity.SysMenu;
import com.github.link2fun.support.core.domain.entity.SysRole;
import com.github.link2fun.support.core.domain.entity.SysUser;
import com.github.link2fun.support.core.domain.entity.proxy.SysMenuProxy;
import com.github.link2fun.support.core.domain.entity.proxy.SysRoleProxy;
import com.github.link2fun.support.core.tree.TreeBuilder;
import com.github.link2fun.support.easyquery.UniqueChecker;
import com.github.link2fun.support.exception.ServiceException;
import com.github.link2fun.support.utils.uuid.IdUtils;
import com.github.link2fun.system.domain.vo.MetaVo;
import com.github.link2fun.system.domain.vo.RouterVo;
import com.github.link2fun.system.modular.menu.model.req.SysMenuAddReq;
import com.github.link2fun.system.modular.menu.model.req.SysMenuModifyReq;
import com.github.link2fun.system.modular.menu.model.req.SysMenuSearchReq;
import com.github.link2fun.system.modular.menu.service.ISystemMenuService;
import com.github.link2fun.system.modular.menu.util.MenuUtils;
import com.github.link2fun.system.modular.role.service.ISystemRoleService;
import com.github.link2fun.system.modular.rolemenu.RoleMenuRelation;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.data.tran.TranPolicy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.stream.Collectors;


@Slf4j
@Component
public class SystemMenuServiceImpl implements ISystemMenuService {

  @Inject
  private ISystemMenuService self;

  @Inject
  private RoleMenuRelation roleMenuRelation;

  @Inject
  private ISystemRoleService roleService;

  @Inject
  private AggregateDeleter aggregateDeleter;

  @Inject
  private AuthCacheInvalidator authCacheInvalidator;

  @Db
  private EasyEntityQuery entityQuery;


  /**
   * 根据用户查询系统菜单列表
   *
   * @param userId 用户ID
   * @return 菜单列表
   */
  @Override
  public <T> List<T> selectMenuList(final Long userId, final Class<T> resultClass) {
    return self.selectMenuList(new SysMenuSearchReq(), userId, resultClass);
  }

  /**
   * 根据用户查询系统菜单列表
   *
   * @param searchReq 菜单查询条件
   * @param userId    用户ID
   * @return 菜单列表
   */
  @Override
  public <T> List<T> selectMenuList(final SysMenuSearchReq searchReq, final Long userId, final Class<T> resultClass) {
    if (SysUser.isSuperAdmin(userId)) {
      // 如果是超管，返回所有菜单
      return entityQuery.queryable(SysMenu.class)
        .where(menu -> {
          menu.menuName().like(StrUtil.isNotBlank(searchReq.getMenuName()), searchReq.getMenuName());
          menu.visible().eq(StrUtil.isNotBlank(searchReq.getVisible()), searchReq.getVisible());
          menu.status().eq(StrUtil.isNotBlank(searchReq.getStatus()), searchReq.getStatus());
        })
        .selectAutoInclude(resultClass)
        .toList();
    }


    return entityQuery.queryable(SysMenu.class).asAlias("menu")
      .where(menu -> {
        menu.menuName().like(StrUtil.isNotBlank(searchReq.getMenuName()), searchReq.getMenuName());
        menu.visible().eq(StrUtil.isNotBlank(searchReq.getVisible()), searchReq.getVisible());
        menu.status().eq(StrUtil.isNotBlank(searchReq.getStatus()), searchReq.getStatus());
      })
      .where(menu -> {
        if (IdUtils.isIdValid(userId)) {
          // 菜单须经由启用角色关联到当前用户, 停用角色不再授予菜单
          menu.roleMenuList().any(roleMenu -> {
            roleMenu.role().status().eq(UserConstants.NORMAL);
            roleMenu.role().userRoleList().any(userRole -> userRole.userId().eq(userId));
          });
        }
      })
      .selectAutoInclude(resultClass)
      .toList();

  }

  /**
   * 根据角色ID查询权限
   *
   * @param roleId 角色ID
   * @return 权限列表
   */
  @Override
  public List<String> selectMenuPermsByRoleId(final Long roleId) {

    List<String> permsList = entityQuery.queryable(SysMenu.class)
      .where(menu -> {
        menu.status().eq(UserConstants.NORMAL);
        // 权限须来自角色勾选且角色启用, 停用角色不再授予权限
        menu.roleMenuList().any(roleMenu -> {
          roleMenu.roleId().eq(roleId);
          roleMenu.role().status().eq(UserConstants.NORMAL);
        });
      })
      .selectColumn(SysMenuProxy::perms)
      .toList();

    return permsList.stream()
      .filter(StrUtil::isNotBlank)
      .distinct()
      .collect(Collectors.toList());
  }

  /** 根据角色Key查询权限; 角色已不存在时返回空集合并告警, 不打断调用方 */
  @Override
  public List<String> selectMenuPermsByRoleKey(final String roleKey) {

    final SysRole role = roleService.selectRoleByRoleKey(roleKey);
    if (role == null) {
      log.warn("[授权事实] 会话中的角色标识在库里已不存在, 按无权限处理: roleKey={}", roleKey);
      return List.of();
    }
    return self.selectMenuPermsByRoleId(role.getRoleId());
  }

  /**
   * 根据用户ID查询菜单树信息
   *
   * @param userId 用户ID
   * @return 菜单列表
   */
  @Override
  public List<SysMenuDTO> selectMenuTreeByUserId(final Long userId) {
    final List<SysMenuDTO> menuList;
    if (SysUser.isSuperAdmin(userId)) {

      menuList = self.selectMenuTreeAll(SysMenuDTO.class);

    } else {
      menuList = self.selectMenuList(userId, SysMenuDTO.class);
    }

    return MenuUtils.getChildPerms(menuList, 0L);
  }

  /**
   * 根据角色ID查询菜单树信息
   *
   * @param roleId 角色ID
   * @return 选中菜单列表
   */
  @Override
  public List<Long> listCheckedMenuIdsByRoleId(final Long roleId) {

    Boolean menuCheckStrictly = entityQuery.queryable(SysRole.class)
      .whereById(roleId)
      .select(SysRoleProxy::menuCheckStrictly)
      .singleNotNull();

    return self.listCheckedMenuIdsByRoleId(roleId, menuCheckStrictly);

  }

  /**
   * 构建前端路由所需要的菜单
   *
   * @param menus 菜单列表
   * @return 路由列表
   */
  @Override
  public List<RouterVo> buildMenus(final List<SysMenuDTO> menus) {
    List<RouterVo> routers = new LinkedList<>();
    for (SysMenuDTO menu : menus) {
      RouterVo router = new RouterVo();
      router.setHidden("1".equals(menu.getVisible()));
      router.setName(MenuUtils.getRouteName(menu));
      router.setPath(MenuUtils.getRouterPath(menu));

      router.setComponent(MenuUtils.getComponent(menu));
      router.setQuery(menu.getQuery());
      router.setMeta(new MetaVo(menu.getMenuName(), menu.getIcon(), StrUtil.equals("1", menu.getIsCache()), menu.getPath()));
      List<SysMenuDTO> cMenus = menu.getChildren();
      if (CollectionUtil.isNotEmpty(cMenus) && UserConstants.TYPE_DIR.equals(menu.getMenuType())) {
        router.setAlwaysShow(true);
        router.setRedirect("noRedirect");
        router.setChildren(buildMenus(cMenus));
      } else if (MenuUtils.isMenuFrame(menu)) {
        router.setMeta(null);
        List<RouterVo> childrenList = new ArrayList<>();
        RouterVo children = new RouterVo();
        children.setPath(menu.getPath());
        children.setComponent(menu.getComponent());
        children.setName(NamingCase.toPascalCase(menu.getPath()));
        children.setMeta(new MetaVo(menu.getMenuName(), menu.getIcon(), StrUtil.equals("1", menu.getIsCache()), menu.getPath()));
        children.setQuery(menu.getQuery());
        childrenList.add(children);
        router.setChildren(childrenList);
      } else if (menu.getParentId().intValue() == 0 && MenuUtils.isInnerLink(menu)) {
        router.setMeta(new MetaVo(menu.getMenuName(), menu.getIcon()));
        router.setPath("/");
        List<RouterVo> childrenList = new ArrayList<>();
        RouterVo children = new RouterVo();
        String routerPath = MenuUtils.innerLinkReplaceEach(menu.getPath());
        children.setPath(routerPath);
        children.setComponent(UserConstants.INNER_LINK);
        children.setName(NamingCase.toPascalCase(routerPath));
        children.setMeta(new MetaVo(menu.getMenuName(), menu.getIcon(), menu.getPath()));
        childrenList.add(children);
        router.setChildren(childrenList);
      }
      routers.add(router);
    }
    return routers;
  }

  /**
   * 构建前端所需要树结构
   *
   * @param menus 菜单列表
   * @return 树结构列表
   */
  @Override
  public List<SysMenuDTO> buildMenuTree(final List<SysMenuDTO> menus) {
    return TreeBuilder.build(menus, SysMenuDTO::getMenuId, SysMenuDTO::getParentId, SysMenuDTO::setChildren);
  }

  /**
   * 构建前端所需要下拉树结构
   *
   * @param menus 菜单列表
   * @return 下拉树结构列表
   */
  @Override
  public List<TreeSelect> buildMenuTreeSelect(final List<SysMenuDTO> menus) {
    List<SysMenuDTO> menuTrees = buildMenuTree(menus);
    return menuTrees.stream().map(TreeSelect::new).collect(Collectors.toList());
  }

  /**
   * 根据菜单ID查询信息
   *
   * @param menuId 菜单ID
   * @return 菜单信息
   */
  @Override
  public <T> T selectMenuById(final Long menuId, final Class<T> resultClass) {
    return entityQuery.queryable(SysMenu.class).whereById(menuId).selectAutoInclude(resultClass).singleOrNull();
  }

  /**
   * 是否存在菜单子节点
   *
   * @param menuId 菜单ID
   * @return 结果 true 存在 false 不存在
   */
  private boolean hasChildByMenuId(final Long menuId) {
    return entityQuery.queryable(SysMenu.class)
      .where(menu -> menu.parentId().eq(menuId))
      .any();
  }

  /**
   * 查询菜单是否存在角色
   *
   * @param menuId 菜单ID
   * @return 结果 true 存在 false 不存在
   */
  private boolean checkMenuExistRole(final Long menuId) {
    return roleMenuRelation.countByMenuId(menuId) > 0L;
  }

  /**
   * 校验菜单名称唯一性及外链地址格式, 不通过时抛出业务异常
   *
   * @param action 操作描述(如 "新增"/"修改"), 用于拼接错误文案
   * @param menu   菜单信息
   */
  private void checkMenuFieldUnique(final String action, final SysMenu menu) {
    UniqueChecker.checkOccupied(entityQuery.queryable(SysMenu.class)
        .where(_menu -> {
          _menu.parentId().eq(menu.getParentId());
          _menu.menuName().eq(menu.getMenuName());
          _menu.menuId().ne(IdUtils.isIdValid(menu.getMenuId()), menu.getMenuId());
        }).any(),
      () -> action + "菜单'" + menu.getMenuName() + "'失败，菜单名称已存在");
    checkMenuPathFormat(action, menu);
  }

  /** 校验外链菜单的地址必须以 http(s):// 开头 */
  private void checkMenuPathFormat(final String action, final SysMenu menu) {
    if (UserConstants.YES_FRAME.equals(menu.getIsFrame()) && !StrUtil.startWithAny(menu.getPath(), Constants.HTTP, Constants.HTTPS)) {
      throw new ServiceException(action + "菜单'" + menu.getMenuName() + "'失败，地址必须以http(s)://开头");
    }
    // 权限码是单个标识(如 @SaCheckPermission("system:user:list") 的入参), 含分隔符会被误读成多个权限
    if (StrUtil.contains(menu.getPerms(), StrUtil.COMMA)) {
      throw new ServiceException(action + "菜单'" + menu.getMenuName() + "'失败，权限字符串不能包含逗号");
    }
  }

  /**
   * 新增保存菜单信息
   *
   * @param addReq 新增菜单请求
   * @return 结果
   */
  @Transaction
  @Override
  public long insertMenu(final SysMenuAddReq addReq) {
    final SysMenu menu = BeanUtil.toBean(addReq, SysMenu.class);
    checkMenuFieldUnique("新增", menu);
    // 新菜单无角色引用, 无需失效
    return entityQuery.insertable(menu)
      .setSQLStrategy(SQLExecuteStrategyEnum.ALL_COLUMNS)
      .executeRows(true);
  }

  /**
   * 修改保存菜单信息
   *
   * @param modifyReq 修改菜单请求
   * @return 结果
   */
  @Transaction
  @Override
  public long updateMenu(final SysMenuModifyReq modifyReq) {
    final SysMenu menu = BeanUtil.toBean(modifyReq, SysMenu.class);
    checkMenuFieldUnique("修改", menu);
    if (menu.getMenuId().equals(menu.getParentId())) {
      throw new ServiceException("修改菜单'" + menu.getMenuName() + "'失败，上级菜单不能选择自己");
    }
    final long rows = entityQuery.updatable(menu)
      .setSQLStrategy(SQLExecuteStrategyEnum.ONLY_NOT_NULL_COLUMNS)
      .executeRows();
    // 权限码/状态只进入引用它的角色的缓存
    authCacheInvalidator.onMenusChanged(List.of(menu.getMenuId()));
    return rows;
  }

  /**
   * 删除菜单管理信息
   *
   * @param menuId 菜单ID
   * @return 结果
   */
  @Transaction
  @Override
  public long deleteMenuById(final Long menuId) {
    // 守卫已保证能删成功的菜单无角色引用, 无需失效
    return aggregateDeleter.delete(AggregateDeletePlan.of(Collections.singletonList(menuId))
      .guardPerId(id -> {
        if (hasChildByMenuId(id)) {
          throw new ServiceException("存在子菜单,不允许删除");
        }
        if (checkMenuExistRole(id)) {
          throw new ServiceException("菜单已分配,不允许删除");
        }
      })
      .delete(ids -> entityQuery.deletable(SysMenu.class)
        .allowDeleteStatement(true)
        .where(menu -> menu.menuId().in(ids))
        .executeRows()));
  }

  @Transaction(policy = TranPolicy.supports)
  @Override
  public <T> List<T> selectMenuTreeAll(final Class<T> resultClass) {
    return entityQuery.queryable(SysMenu.class)
      .where(menu -> {
        menu.menuType().in(new String[]{"M", "C"});
        menu.status().eq(UserConstants.NORMAL);
      })
      .orderBy(menu -> {
        menu.parentId().asc();
        menu.orderNum().asc();
      })
      .selectAutoInclude(resultClass)
      .toList();
  }

  @Override
  public List<Long> listCheckedMenuIdsByRoleId(Long roleId, boolean menuCheckStrictly) {
    return entityQuery.queryable(SysMenu.class)
      .where(menu -> {
        menu.roleMenuList().any(roleMenu -> roleMenu.roleId().eq(roleId));
        if (menuCheckStrictly) {
          // 严格勾选: 排除已勾选菜单的父节点, 只回显该角色勾选的叶子
          Query<Long> checkedParentIds = entityQuery.queryable(SysMenu.class)
            .where(_menu -> _menu.roleMenuList().any(_roleMenu -> _roleMenu.roleId().eq(roleId)))
            .selectColumn(SysMenuProxy::parentId);

          menu.menuId().notIn(checkedParentIds);
        }
      })
      .selectColumn(SysMenuProxy::menuId)
      .toList();
  }


}
