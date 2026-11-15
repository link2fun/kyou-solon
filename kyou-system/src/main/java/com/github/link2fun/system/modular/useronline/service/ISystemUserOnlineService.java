package com.github.link2fun.system.modular.useronline.service;


import com.github.link2fun.support.core.domain.model.SessionUser;
import com.github.link2fun.support.core.page.Page;
import com.github.link2fun.system.domain.SysUserOnline;

/**
 * 在线用户 服务层
 *
 * @author ruoyi
 */
public interface ISystemUserOnlineService {

  /** 查询在线用户列表: 按登录地址/用户名称包含匹配, 最近登录的排前面 */
  Page<SysUserOnline> selectOnlineUserList(Page<SessionUser> pageRequest, String ipaddr, String userName);
}
