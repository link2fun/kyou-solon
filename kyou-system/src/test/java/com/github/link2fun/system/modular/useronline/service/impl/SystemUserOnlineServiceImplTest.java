package com.github.link2fun.system.modular.useronline.service.impl;

import com.github.link2fun.support.core.domain.dto.SysUserDTO;
import com.github.link2fun.support.core.domain.model.SessionUser;
import com.github.link2fun.support.core.page.Page;
import com.github.link2fun.system.domain.SysUserOnline;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 在线用户列表: 过滤、排序与分页的顺序
 */
class SystemUserOnlineServiceImplTest {

  private final SystemUserOnlineServiceImpl service = new SystemUserOnlineServiceImpl();

  @Test
  @DisplayName("先过滤全部会话再分页: 落在第 2 页的匹配项也能出现, total 是过滤后总数")
  void filtersBeforePaging() {
    final List<SessionUser> sessions = List.of(
      session("u1", "10.0.0.1", 5000L, true),
      session("u2", "10.0.0.2", 4000L, true),
      session("target", "10.0.0.3", 1000L, true),
      session("u4", "10.0.0.4", 3000L, true),
      session("u5", "10.0.0.5", 2000L, true));

    final Page<SysUserOnline> page = service.pageOnlineUsers(sessions, Page.of(1, 2), null, "target");

    assertEquals(1, page.getTotal(), "total 应是过滤后的 1 条");
    assertEquals(List.of("target"), names(page), "匹配项不能因为先切片而丢失");
  }

  @Test
  @DisplayName("IP 与用户名都按包含匹配, 两个条件同时生效")
  void matchesByContains() {
    final List<SessionUser> sessions = List.of(
      session("admin", "192.168.1.10", 2000L, true),
      session("ry", "10.0.0.8", 1000L, true));

    assertEquals(List.of("admin"), names(service.pageOnlineUsers(sessions, Page.of(1, 10), "192.168", "adm")),
      "IP 与用户名同时包含时命中");
    assertEquals(List.of("admin"), names(service.pageOnlineUsers(sessions, Page.of(1, 10), "192.168", null)),
      "只给 IP 片段时按包含命中");
    assertEquals(List.of("admin"), names(service.pageOnlineUsers(sessions, Page.of(1, 10), null, "adm")),
      "只给用户片段时按包含命中");
    assertTrue(service.pageOnlineUsers(sessions, Page.of(1, 10), "192.168", "ry").getRecords().isEmpty(),
      "两个条件必须同时满足");
  }

  @Test
  @DisplayName("按登录时间倒序: 翻到第 2 页仍保持连续顺序")
  void sortsByLoginTimeDescAcrossPages() {
    final List<SessionUser> sessions = List.of(
      session("t1000", "10.0.0.1", 1000L, true),
      session("t3000", "10.0.0.3", 3000L, true),
      session("t4000", "10.0.0.4", 4000L, true),
      session("t2000", "10.0.0.2", 2000L, true));

    assertEquals(List.of("t4000", "t3000"), names(service.pageOnlineUsers(sessions, Page.of(1, 2), null, null)));
    assertEquals(List.of("t2000", "t1000"), names(service.pageOnlineUsers(sessions, Page.of(2, 2), null, null)));
  }

  @Test
  @DisplayName("缺用户信息的会话不计入 rows 与 total")
  void excludesSessionsWithoutUser() {
    final List<SessionUser> sessions = List.of(
      session("alive", "10.0.0.1", 1000L, true),
      session("ghost", "10.0.0.2", 2000L, false));

    final Page<SysUserOnline> page = service.pageOnlineUsers(sessions, Page.of(1, 10), null, null);

    assertEquals(1, page.getTotal(), "total 只算能转换出在线用户行的会话");
    assertEquals(List.of("alive"), names(page));
  }

  private static List<String> names(final Page<SysUserOnline> page) {
    return page.getRecords().stream().map(SysUserOnline::getUserName).toList();
  }

  private static SessionUser session(final String userName, final String ipaddr,
                                     final Long loginTime, final boolean withUser) {
    final SessionUser session = new SessionUser();
    session.setToken("token-" + userName);
    session.setIpaddr(ipaddr);
    session.setLoginTime(loginTime);
    if (withUser) {
      final SysUserDTO user = new SysUserDTO();
      user.setUserName(userName);
      session.setUser(user);
    }
    return session;
  }
}
