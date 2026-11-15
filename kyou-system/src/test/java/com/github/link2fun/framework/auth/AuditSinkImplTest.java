package com.github.link2fun.framework.auth;

import com.github.link2fun.support.constant.Constants;
import com.github.link2fun.support.core.page.Page;
import com.github.link2fun.system.modular.logininfo.model.SysLoginInfo;
import com.github.link2fun.system.modular.logininfo.model.req.SysLoginInfoSearchReq;
import com.github.link2fun.system.modular.logininfo.service.ISystemLoginInfoService;
import com.github.link2fun.system.modular.operlog.model.SysOperLog;
import com.github.link2fun.system.modular.operlog.model.req.SysOperLogSearchReq;
import com.github.link2fun.system.modular.operlog.service.ISystemOperLogService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** 审计落库语义: 字段映射走同步等待, 停机排空用真实线程池验证在途任务不丢 */
class AuditSinkImplTest {

  private static final String CHROME_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

  private final RecordingLoginInfoService loginInfoService = new RecordingLoginInfoService();

  private final RecordingOperLogService operLogService = new RecordingOperLogService();

  @Test
  @DisplayName("登录事件: 客户端字段完整映射到 SysLoginInfo")
  void loginEventMapsClientFields() throws InterruptedException {
    final ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      final AuditSinkImpl sink = new AuditSinkImpl(
        () -> new ClientInfo(CHROME_UA, "192.168.1.100"),
        loginInfoService, operLogService, pool, ip -> "局域网");
      final CountDownLatch done = new CountDownLatch(1);
      loginInfoService.onInsert = done::countDown;

      sink.loginEvent("tester", "Success", true, "登录成功");

      assertTrue(done.await(2, TimeUnit.SECONDS), "异步审计应在 2 秒内落库");
      assertEquals(1, loginInfoService.records.size());
      final SysLoginInfo record = loginInfoService.records.get(0);
      assertEquals("tester", record.getUserName());
      assertEquals("192.168.1.100", record.getIpaddr());
      assertEquals("局域网", record.getLoginLocation());
      assertEquals("Chrome", record.getBrowser());
      assertNotEquals("Unknown", record.getOs());
      assertEquals(Constants.SUCCESS, record.getStatus());
      assertEquals("登录成功", record.getMsg());
      assertNotNull(record.getLoginTime());
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  @DisplayName("登录事件: 无 UserAgent 时浏览器与系统记 Unknown, 失败事件状态为 Error")
  void loginEventDefaultsWhenAgentMissing() throws InterruptedException {
    final ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      final AuditSinkImpl sink = new AuditSinkImpl(
        () -> new ClientInfo(null, "10.0.0.8"),
        loginInfoService, operLogService, pool, ip -> "内网IP");
      final CountDownLatch done = new CountDownLatch(1);
      loginInfoService.onInsert = done::countDown;

      sink.loginEvent("tester", "Error", false, "密码不匹配");

      assertTrue(done.await(2, TimeUnit.SECONDS));
      final SysLoginInfo record = loginInfoService.records.get(0);
      assertEquals("Unknown", record.getBrowser());
      assertEquals("Unknown", record.getOs());
      assertEquals(Constants.FAIL, record.getStatus());
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  @DisplayName("操作事件: 落库前按操作 IP 补全操作地点")
  void operEventResolvesLocation() throws InterruptedException {
    final ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      final AuditSinkImpl sink = new AuditSinkImpl(
        () -> new ClientInfo(CHROME_UA, "127.0.0.1"),
        loginInfoService, operLogService, pool, ip -> "地址-" + ip);
      final CountDownLatch done = new CountDownLatch(1);
      operLogService.onInsert = done::countDown;

      final SysOperLog operLog = new SysOperLog();
      operLog.setOperIp("10.0.0.8");
      sink.operEvent(operLog);

      assertTrue(done.await(2, TimeUnit.SECONDS));
      assertEquals(1, operLogService.records.size());
      assertEquals("地址-10.0.0.8", operLogService.records.get(0).getOperLocation());
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  @DisplayName("停机排空: shutdown 等在途任务完成, 任务结果不丢")
  void shutdownDrainsInFlightTask() throws InterruptedException {
    final ExecutorService pool = AuditSinkImpl.buildTtlExecutor();
    final CountDownLatch taskStarted = new CountDownLatch(1);
    final CountDownLatch gate = new CountDownLatch(1);
    final AuditSinkImpl sink = new AuditSinkImpl(
      () -> new ClientInfo(null, "127.0.0.1"),
      loginInfoService, operLogService, pool, ip -> "内网IP");

    pool.execute(() -> {
      taskStarted.countDown();
      awaitQuietly(gate);
      loginInfoService.insertLoginInfo(new SysLoginInfo());
    });
    assertTrue(taskStarted.await(2, TimeUnit.SECONDS), "在途任务应已开跑");

    final Thread closer = new Thread(sink::shutdown, "audit-shutdown-test");
    closer.start();
    gate.countDown();
    closer.join(5000);

    assertFalse(closer.isAlive(), "shutdown 应等到排空后返回");
    assertTrue(pool.isTerminated());
    assertEquals(1, loginInfoService.insertCalls.get());
  }

  private static void awaitQuietly(final CountDownLatch latch) {
    try {
      latch.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /** 记录型登录日志服务 */
  static class RecordingLoginInfoService implements ISystemLoginInfoService {

    final List<SysLoginInfo> records = new java.util.ArrayList<>();

    final java.util.concurrent.atomic.AtomicInteger insertCalls = new java.util.concurrent.atomic.AtomicInteger();

    volatile Runnable onInsert = () -> {
    };

    @Override
    public void insertLoginInfo(SysLoginInfo loginInfo) {
      insertCalls.incrementAndGet();
      records.add(loginInfo);
      onInsert.run();
    }

    @Override
    public <T> Page<T> selectLoginInfoList(Page<T> pageRequest, SysLoginInfoSearchReq searchReq, Class<T> resultClass) {
      throw new UnsupportedOperationException();
    }

    @Override
    public boolean deleteLoginInfoByIds(List<Long> infoIds) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void cleanLoginInfo() {
      throw new UnsupportedOperationException();
    }
  }

  /** 记录型操作日志服务 */
  static class RecordingOperLogService implements ISystemOperLogService {

    final List<SysOperLog> records = new java.util.ArrayList<>();

    volatile Runnable onInsert = () -> {
    };

    @Override
    public void insertOperlog(SysOperLog operLog) {
      records.add(operLog);
      onInsert.run();
    }

    @Override
    public <T> Page<T> selectOperLogList(Page<T> pageRequest, SysOperLogSearchReq searchReq, Class<T> resultClass) {
      throw new UnsupportedOperationException();
    }

    @Override
    public long deleteOperLogByIds(List<Long> operIds) {
      throw new UnsupportedOperationException();
    }

    @Override
    public SysOperLog selectOperLogById(Long operId) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void cleanOperLog() {
      throw new UnsupportedOperationException();
    }
  }
}
