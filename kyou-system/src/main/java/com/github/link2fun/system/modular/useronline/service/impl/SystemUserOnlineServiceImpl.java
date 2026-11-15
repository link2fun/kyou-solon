package com.github.link2fun.system.modular.useronline.service.impl;

import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.github.link2fun.support.context.action.tool.SaSessionBizTool;
import com.github.link2fun.support.core.domain.model.SessionUser;
import com.github.link2fun.support.core.page.Page;
import com.github.link2fun.system.domain.SysUserOnline;
import com.github.link2fun.system.modular.useronline.service.ISystemUserOnlineService;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

@Slf4j
@Component
public class SystemUserOnlineServiceImpl implements ISystemUserOnlineService {

  /** 查询在线用户列表: 先按条件过滤全部会话, 再排序分页 */
  @Override
  public Page<SysUserOnline> selectOnlineUserList(final Page<SessionUser> pageRequest,
                                                  final String ipaddr, final String userName) {
    return pageOnlineUsers(SaSessionBizTool.listOnlineSessionUsers(), pageRequest, ipaddr, userName);
  }

  /** 过滤、排序、分页再转换; 包私有供单测直接喂会话列表 */
  Page<SysUserOnline> pageOnlineUsers(final List<SessionUser> sessions, final Page<SessionUser> pageRequest,
                                      final String ipaddr, final String userName) {
    final List<SessionUser> matched = sessions.stream()
      .filter(session -> Objects.nonNull(session.getUser()))
      .filter(session -> matches(session, ipaddr, userName))
      .sorted(Comparator.comparing(SessionUser::getLoginTime, Comparator.nullsLast(Comparator.reverseOrder())))
      .toList();

    final Page<SessionUser> page = pageRequest.buildPage(matched);
    return page.convert(page.getRecords().stream().map(this::toUserOnline).toList());
  }

  /** IP 与用户名都按包含匹配, 空条件不参与过滤 */
  private boolean matches(final SessionUser session, final String ipaddr, final String userName) {
    final boolean ipMatches = StrUtil.isBlank(ipaddr) || StrUtil.contains(session.getIpaddr(), ipaddr);
    final boolean nameMatches = StrUtil.isBlank(userName) || StrUtil.contains(session.getUsername(), userName);
    return ipMatches && nameMatches;
  }

  /** 会话转在线用户行 */
  private SysUserOnline toUserOnline(final SessionUser session) {
    final SysUserOnline online = new SysUserOnline();
    online.setTokenId(session.getToken());
    online.setUserName(session.getUsername());
    online.setIpaddr(session.getIpaddr());
    online.setLoginLocation(session.getLoginLocation());
    online.setBrowser(session.getBrowser());
    online.setOs(session.getOs());
    online.setLoginTime(session.getLoginTime());
    if (ObjectUtil.isNotNull(session.getUser().getDept())) {
      online.setDeptName(session.getUser().getDept().getDeptName());
    }
    return online;
  }
}
