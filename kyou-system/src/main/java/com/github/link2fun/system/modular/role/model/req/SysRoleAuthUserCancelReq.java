package com.github.link2fun.system.modular.role.model.req;

import lombok.Getter;
import lombok.Setter;

/**
 * 取消用户授权请求
 */
@Getter
@Setter
public class SysRoleAuthUserCancelReq {

  /** 用户 id */
  private Long userId;

  /** 角色 id */
  private Long roleId;
}
