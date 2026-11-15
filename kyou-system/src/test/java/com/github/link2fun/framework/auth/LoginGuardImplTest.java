package com.github.link2fun.framework.auth;

import com.github.link2fun.framework.password.PasswordEncoder;
import com.github.link2fun.support.constant.UserConstants;
import com.github.link2fun.support.context.action.ActionContext;
import com.github.link2fun.support.context.cache.service.RedisCache;
import com.github.link2fun.support.context.config.service.IConfigHolder;
import com.github.link2fun.support.core.domain.dto.SysUserDTO;
import com.github.link2fun.support.core.domain.entity.SysUser;
import com.github.link2fun.support.core.domain.model.LoginBody;
import com.github.link2fun.support.core.domain.model.RegisterBody;
import com.github.link2fun.support.core.domain.model.SessionUser;
import com.github.link2fun.support.core.page.Page;
import com.github.link2fun.support.exception.ServiceException;
import com.github.link2fun.support.exception.user.*;
import com.github.link2fun.system.modular.user.model.dto.AllocatedUserDTO;
import com.github.link2fun.system.modular.user.model.req.*;
import com.github.link2fun.system.modular.user.service.ISystemUserService;
import com.github.link2fun.system.tool.SystemConfigContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.temporal.TemporalUnit;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 登录/注销/注册准入语义: fake 全部端口, 断言异常、审计事件与缓存副作用; 消息码原样回传便于定位发射点 */
class LoginGuardImplTest {

  private final FakeRedisCache cache = new FakeRedisCache();

  private final FakeUserService userService = new FakeUserService();

  private final RecordingAuditSink auditSink = new RecordingAuditSink();

  private final Map<String, Object> config = new HashMap<>();

  @BeforeEach
  void wireConfigHolder() {
    SystemConfigContext.setConfigHolder(new IConfigHolder() {
      @Override
      public void reloadAll() {
      }

      @Override
      public Object get(String configKey) {
        return config.get(configKey);
      }

      @Override
      public void put(String configKey, Object configValue) {
      }

      @Override
      public void remove(String configKey) {
      }
    });
  }

  @AfterEach
  void unwireConfigHolder() {
    SystemConfigContext.setConfigHolder(null);
  }

  /** 默认关门验证码与注册, 单个用例自行开启 */
  private LoginGuardImpl guard() {
    config.putIfAbsent("sys.account.captchaEnabled", "false");
    config.putIfAbsent("sys.account.registerUser", "false");
    return new LoginGuardImpl(userService, cache, passwordEncoder(), auditSink,
      () -> new ClientInfo("JUnit/5", "127.0.0.1"),
      3, 30, (code, args) -> code,
      user -> {
        final SessionUser sessionUser = new SessionUser();
        sessionUser.setUserId(user.getUserId());
        sessionUser.setToken("token-" + user.getUserName());
        return sessionUser;
      },
      () -> "tester", () -> true, () -> {
    });
  }

  private LoginBody body(final String username, final String password) {
    final LoginBody loginBody = new LoginBody();
    loginBody.setUsername(username);
    loginBody.setPassword(password);
    return loginBody;
  }

  private SysUserDTO user(final String username, final String encodedPassword) {
    final SysUserDTO sysUser = new SysUserDTO();
    sysUser.setUserId(7L);
    sysUser.setUserName(username);
    sysUser.setPassword(encodedPassword);
    sysUser.setStatus(UserConstants.NORMAL);
    userService.byUserName = sysUser;
    return sysUser;
  }

  private PasswordEncoder passwordEncoder() {
    return new PasswordEncoder() {
      @Override
      public String encode(String rawPassword) {
        return "enc(" + rawPassword + ")";
      }

      @Override
      public boolean matches(String rawPassword, String encodedPassword) {
        userService.matchCalls++;
        return encodedPassword.equals("enc(" + rawPassword + ")");
      }
    };
  }

  @Test
  @DisplayName("登录成功: 发审计、回写登录信息、清空历史重试计数")
  void loginSuccessAuditsAndClearsRetry() {
    final LoginGuardImpl guard = guard();
    user("tester", "enc(right)");
    cache.store.put("pwd_err_cnt:tester", 2);

    final String token = guard.login(body("tester", "right"));

    assertEquals("token-tester", token);
    assertEquals(List.of("tester|Success|true|user.login.success"), auditSink.loginEvents);
    assertNotNull(userService.updatedProfile);
    assertEquals(7L, userService.updatedProfile.getUserId());
    assertFalse(cache.store.containsKey("pwd_err_cnt:tester"));
  }

  @Test
  @DisplayName("账号不存在: 归为密码不匹配, 不泄露账号存在性")
  void loginFailsWhenUserMissing() {
    final LoginGuardImpl guard = guard();

    assertThrows(UserPasswordNotMatchException.class, () -> guard.login(body("nobody", "right")));

    assertEquals(List.of("nobody|Error|false|user.not.exists"), auditSink.loginEvents);
    assertEquals(0, userService.matchCalls);
  }

  @Test
  @DisplayName("密码不匹配: 重试计数加一并发审计")
  void loginFailureIncrementsRetryCount() {
    final LoginGuardImpl guard = guard();
    user("tester", "enc(right)");
    cache.store.put("pwd_err_cnt:tester", 1);

    assertThrows(UserPasswordNotMatchException.class, () -> guard.login(body("tester", "wrong")));

    assertEquals(2, cache.store.get("pwd_err_cnt:tester"));
    assertEquals(List.of("tester|Error|false|user.password.not.match"), auditSink.loginEvents);
  }

  @Test
  @DisplayName("重试达到上限: 直接锁定, 不再比对密码")
  void loginLocksOutAtMaxRetry() {
    final LoginGuardImpl guard = guard();
    user("tester", "enc(right)");
    cache.store.put("pwd_err_cnt:tester", 3);

    assertThrows(UserPasswordRetryLimitExceedException.class, () -> guard.login(body("tester", "right")));

    assertEquals(0, userService.matchCalls);
    assertEquals(List.of("tester|Error|false|user.password.retry.limit.exceed"), auditSink.loginEvents);
  }

  @Test
  @DisplayName("停用账号: 密码正确也拒绝")
  void loginRejectsDisabledAccount() {
    final LoginGuardImpl guard = guard();
    user("tester", "enc(right)").setStatus(UserConstants.USER_DISABLE);

    assertThrows(UserBlockedException.class, () -> guard.login(body("tester", "right")));

    assertEquals(List.of("tester|Error|false|user.blocked"), auditSink.loginEvents);
  }

  @Test
  @DisplayName("验证码过期: 审计后拒绝")
  void captchaExpiredIsAudited() {
    final LoginGuardImpl guard = guard();
    config.put("sys.account.captchaEnabled", "true");

    assertThrows(CaptchaExpireException.class, () -> guard.login(body("tester", "right")));

    assertEquals(List.of("tester|Error|false|user.jcaptcha.expire"), auditSink.loginEvents);
  }

  @Test
  @DisplayName("验证码不匹配: 审计后拒绝; 大小写不敏感")
  void captchaMismatchIsAuditedAndCaseInsensitive() {
    final LoginGuardImpl guard = guard();
    user("tester", "enc(right)");
    config.put("sys.account.captchaEnabled", "true");
    cache.store.put("captcha_codes:uuid-1", "AbCd");

    final LoginBody wrong = body("tester", "right");
    wrong.setCode("XyZw");
    wrong.setUuid("uuid-1");
    assertThrows(CaptchaException.class, () -> guard.login(wrong));
    assertEquals(List.of("tester|Error|false|user.jcaptcha.error"), auditSink.loginEvents);

    auditSink.loginEvents.clear();
    final LoginBody lowercased = body("tester", "right");
    lowercased.setCode("abcd");
    lowercased.setUuid("uuid-1");
    cache.store.put("captcha_codes:uuid-1", "AbCd");
    assertEquals("token-tester", guard.login(lowercased));
  }

  @Test
  @DisplayName("验证码一次性消费: 用过一次后同 uuid 再试按过期处理")
  void captchaIsConsumedOnUse() {
    final LoginGuardImpl guard = guard();
    user("tester", "enc(right)");
    config.put("sys.account.captchaEnabled", "true");
    cache.store.put("captcha_codes:uuid-1", "AbCd");

    final LoginBody first = body("tester", "right");
    first.setCode("XyZw");
    first.setUuid("uuid-1");
    assertThrows(CaptchaException.class, () -> guard.login(first));

    final LoginBody second = body("tester", "right");
    second.setCode("AbCd");
    second.setUuid("uuid-1");
    assertThrows(CaptchaExpireException.class, () -> guard.login(second));
  }

  @Test
  @DisplayName("账号或密码为空: 直接拒绝并审计")
  void blankCredentialsAreRejected() {
    final LoginGuardImpl guard = guard();

    assertThrows(Exception.class, () -> guard.login(body("", "right")));
    assertThrows(Exception.class, () -> guard.login(body("tester", "")));

    assertEquals(List.of("|Error|false|not.null", "tester|Error|false|not.null"), auditSink.loginEvents);
  }

  @Test
  @DisplayName("IP 命中黑名单: 拒绝登录")
  void blacklistedIpIsRejected() {
    final LoginGuardImpl guard = guard();
    config.put("sys.login.blackIPList", "127.0.0.1");

    assertThrows(Exception.class, () -> guard.login(body("tester", "right")));

    assertEquals(List.of("tester|Error|false|login.blocked"), auditSink.loginEvents);
  }

  @Test
  @DisplayName("未登录时注销: 无审计无会话动作")
  void logoutIsNoopWhenNotLoggedIn() {
    final LoginGuardImpl loggedOut = new LoginGuardImpl(userService, cache, passwordEncoder(), auditSink,
      () -> new ClientInfo("JUnit/5", "127.0.0.1"), 3, 30, (code, args) -> code,
      user -> new SessionUser(), () -> "tester", () -> false, () -> {
      throw new AssertionError("未登录不应触发会话注销");
    });

    loggedOut.logout();

    assertTrue(auditSink.loginEvents.isEmpty());
  }

  @Test
  @DisplayName("注销: 结束会话并发审计")
  void logoutEndsSessionWithAudit() {
    final List<String> actions = new ArrayList<>();

    final LoginGuardImpl custom = new LoginGuardImpl(userService, cache, passwordEncoder(), auditSink,
      () -> new ClientInfo("JUnit/5", "127.0.0.1"), 3, 30, (code, args) -> code,
      user -> new SessionUser(), () -> "tester", () -> true, () -> actions.add("session-logout"));
    custom.logout();

    assertEquals(List.of("session-logout"), actions);
    assertEquals(List.of("tester|Logout|true|user.logout.success"), auditSink.loginEvents);
  }

  @Test
  @DisplayName("注销时读账号名失败: 仍结束会话, 审计缺账号名但不丢事件")
  void logoutSurvivesUsernameFailure() {
    final LoginGuardImpl guard = new LoginGuardImpl(userService, cache, passwordEncoder(), auditSink,
      () -> new ClientInfo("JUnit/5", "127.0.0.1"), 3, 30, (code, args) -> code,
      user -> new SessionUser(),
      () -> {
        throw new IllegalStateException("上下文已失效");
      },
      () -> true, () -> {
    });

    guard.logout();

    assertEquals(List.of("null|Logout|true|user.logout.success"), auditSink.loginEvents);
  }

  @Test
  @DisplayName("注册开关关闭: 直接拒绝且无审计")
  void registerDisabledIsRejectedSilently() {
    final LoginGuardImpl guard = guard();

    assertThrows(ServiceException.class, () -> guard.register(new RegisterBody()));

    assertTrue(auditSink.loginEvents.isEmpty());
  }

  @Test
  @DisplayName("注册: 用户名与密码规则逐项校验")
  void registerValidatesAccountRules() {
    final LoginGuardImpl guard = guard();
    config.put("sys.account.registerUser", "true");

    assertThrows(ServiceException.class, () -> guard.register(registerBody("", "right123")));
    assertThrows(ServiceException.class, () -> guard.register(registerBody("a", "right123")));
    assertThrows(ServiceException.class, () -> guard.register(registerBody("tester", "1234")));

    assertNull(userService.registeredUser);
    assertTrue(auditSink.loginEvents.isEmpty());
  }

  @Test
  @DisplayName("注册: 账号已存在时拒绝")
  void registerRejectsExistingAccount() {
    final LoginGuardImpl guard = guard();
    config.put("sys.account.registerUser", "true");
    cache.store.put("captcha_codes:uuid-1", "AbCd");
    userService.userNameAvailable = false;

    assertThrows(ServiceException.class, () -> guard.register(registerBody("tester", "right123", "AbCd", "uuid-1")));

    assertNull(userService.registeredUser);
  }

  @Test
  @DisplayName("注册成功: 密码编码后落库并发审计")
  void registerSuccessEncodesPassword() {
    final LoginGuardImpl guard = guard();
    config.put("sys.account.registerUser", "true");
    cache.store.put("captcha_codes:uuid-1", "AbCd");

    guard.register(registerBody("tester", "right123", "AbCd", "uuid-1"));

    assertEquals("enc(right123)", userService.registeredUser.getPassword());
    assertEquals("tester", userService.registeredUser.getNickName());
    assertEquals(List.of("tester|Register|true|user.register.success"), auditSink.loginEvents);
  }

  @Test
  @DisplayName("解锁: 清除指定账号的重试计数")
  void unlockClearsRetryCount() {
    final LoginGuardImpl guard = guard();
    cache.store.put("pwd_err_cnt:tester", 3);

    guard.unlock("tester");

    assertFalse(cache.store.containsKey("pwd_err_cnt:tester"));
  }

  private RegisterBody registerBody(final String username, final String password) {
    final RegisterBody registerBody = new RegisterBody();
    registerBody.setUsername(username);
    registerBody.setPassword(password);
    return registerBody;
  }

  private RegisterBody registerBody(final String username, final String password, final String code, final String uuid) {
    final RegisterBody registerBody = registerBody(username, password);
    registerBody.setCode(code);
    registerBody.setUuid(uuid);
    return registerBody;
  }

  /** 记录型审计端口: 每条事件记为 "用户|事件|结果|消息码" */
  static class RecordingAuditSink implements AuditSink {

    final List<String> loginEvents = new ArrayList<>();

    @Override
    public void loginEvent(String username, String event, boolean success, String message) {
      loginEvents.add(username + "|" + event + "|" + success + "|" + message);
    }

    @Override
    public void operEvent(com.github.link2fun.system.modular.operlog.model.SysOperLog operLog) {
    }

    @Override
    public void shutdown() {
    }
  }

  /** 内存版缓存: 只实现登录链路用到的方法, 其余一律不支持 */
  static class FakeRedisCache implements RedisCache {

    final Map<String, Object> store = new HashMap<>();

    @Override
    public <T> void set(String key, T value) {
      store.put(key, value);
    }

    @Override
    public <T> void set(String key, T value, Integer timeout, TemporalUnit timeUnit) {
      store.put(key, value);
    }

    @Override
    public <T> void set(String key, T value, Duration duration) {
      store.put(key, value);
    }

    @Override
    public boolean expire(String key, long timeout) {
      return store.containsKey(key);
    }

    @Override
    public boolean expire(String key, long timeout, TemporalUnit unit) {
      return store.containsKey(key);
    }

    @Override
    public long getExpire(String key) {
      return 0;
    }

    @Override
    public Boolean hasKey(String key) {
      return store.containsKey(key);
    }

    @Override
    public <T> T get(String key) {
      return (T) store.get(key);
    }

    @Override
    public boolean del(String key) {
      return store.remove(key) != null;
    }

    @Override
    public boolean del(Iterable<String> keys) {
      throw new UnsupportedOperationException();
    }

    @Override
    public <T> void setList(String key, List<T> dataList) {
      throw new UnsupportedOperationException();
    }

    @Override
    public <T> List<T> getList(String key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public <T> boolean setSet(String key, Set<T> dataSet) {
      throw new UnsupportedOperationException();
    }

    @Override
    public <T> Set<T> getSet(String key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public <T> void setMap(String key, Map<String, T> dataMap) {
      throw new UnsupportedOperationException();
    }

    @Override
    public <T> Map<String, T> getMap(String key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Iterable<String> keys(String pattern) {
      throw new UnsupportedOperationException();
    }
  }

  /** 用户服务 fake: 只实现登录/注册路径用到的四个方法 */
  static class FakeUserService implements ISystemUserService {

    SysUserDTO byUserName;

    SysUser registeredUser;

    SysUser updatedProfile;

    boolean userNameAvailable = true;

    int matchCalls;

    @Override
    public SysUserDTO selectUserByUserName(String userName) {
      return byUserName;
    }

    @Override
    public boolean isUserNameAvailable(String userName) {
      return userNameAvailable;
    }

    @Override
    public boolean registerUser(SysUser user) {
      this.registeredUser = user;
      return true;
    }

    @Override
    public long updateUserProfile(SysUser user) {
      this.updatedProfile = user;
      return 1;
    }

    @Override
    public <T> Page<T> selectUserList(ActionContext context, Page<T> pageRequest, SysUserSearchReq searchReq, Class<T> resultClass) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Page<AllocatedUserDTO> selectAllocatedList(ActionContext context, Page<AllocatedUserDTO> pageRequest, SysUserSearchReq searchReq) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Page<AllocatedUserDTO> selectUnallocatedList(ActionContext context, Page<AllocatedUserDTO> pageRequest, SysUserSearchReq searchReq) {
      throw new UnsupportedOperationException();
    }

    @Override
    public SysUserDTO selectUserById(Long userId) {
      throw new UnsupportedOperationException();
    }

    @Override
    public String joinRoleNamesByUserName(String userName) {
      throw new UnsupportedOperationException();
    }

    @Override
    public String joinPostNamesByUserName(String userName) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Long insertUser(SysUserReq.AddReq user) {
      throw new UnsupportedOperationException();
    }

    @Override
    public long updateUser(ActionContext context, SysUserReq.UpdateReq user) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void assignRoles(ActionContext context, Long userId, List<Long> roleIds) {
      throw new UnsupportedOperationException();
    }

    @Override
    public long updateUserStatus(ActionContext context, SysUserChangeStatusReq changeStatusReq) {
      throw new UnsupportedOperationException();
    }

    @Override
    public long updateMyProfile(Long userId, SysUserProfileModifyReq modifyReq) {
      throw new UnsupportedOperationException();
    }

    @Override
    public boolean updateMyAvatar(Long userId, String userName, String avatar) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void updateMyPassword(Long userId, String userName, String oldPassword, String newPassword) {
      throw new UnsupportedOperationException();
    }

    @Override
    public String updateMyAvatarFile(Long userId, String userName, org.noear.solon.core.handle.UploadedFile file) {
      throw new UnsupportedOperationException();
    }

    @Override
    public long resetPwd(ActionContext context, SysUserResetPwdReq resetPwdReq) {
      throw new UnsupportedOperationException();
    }

    @Override
    public boolean resetUserPwd(String userName, String password) {
      throw new UnsupportedOperationException();
    }

    @Override
    public boolean deleteUserByIds(ActionContext context, List<Long> userIds) {
      throw new UnsupportedOperationException();
    }

    @Override
    public String importUser(ActionContext context, List<SysUserDTO> userList, Boolean isUpdateSupport, String operName) {
      throw new UnsupportedOperationException();
    }

    @Override
    public boolean checkDeptExistUser(Long deptId) {
      throw new UnsupportedOperationException();
    }

    @Override
    public SysUser getByIdNotNull(long userId) {
      throw new UnsupportedOperationException();
    }
  }
}
