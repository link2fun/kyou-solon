package com.github.link2fun.schedule.modular.job.engine;

import com.github.link2fun.schedule.constant.ScheduleConstants;
import com.github.link2fun.schedule.modular.job.model.SysJob;
import com.github.link2fun.support.exception.ServiceException;
import com.github.link2fun.support.tx.TransactionScope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noear.solon.core.util.RankEntity;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.annotation.Scheduled;
import org.noear.solon.scheduling.scheduled.JobHandler;
import org.noear.solon.scheduling.scheduled.JobHolder;
import org.noear.solon.scheduling.scheduled.JobInterceptor;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 调度绑定的纯内存行为: 暂停语义、未注册抛错、拦截器链路由、clearAll 快照删除、同名重绑自愈、事务提交后执行
 */
class JobBindingTest {

  /** 与引擎同构的内存假件: jobGetAll 是活视图, started 之后的 jobAdd 无条件启动 */
  private static final class FakeJobManager implements IJobManager {
    private final Map<String, JobHolder> jobMap = new HashMap<>();
    private final Set<String> running = new HashSet<>();
    private final List<JobInterceptor> interceptors = new ArrayList<>();
    private boolean started;

    void startEngine() {
      this.started = true;
    }

    @Override
    public void addJobInterceptor(int index, JobInterceptor jobInterceptor) {
      interceptors.add(jobInterceptor);
    }

    @Override
    public boolean hasJobInterceptor() {
      return !interceptors.isEmpty();
    }

    @Override
    public List<RankEntity<JobInterceptor>> getJobInterceptors() {
      final List<RankEntity<JobInterceptor>> ranked = new ArrayList<>();
      interceptors.forEach(interceptor -> ranked.add(new RankEntity<>(interceptor, 0)));
      return ranked;
    }

    @Override
    public JobHolder jobAdd(String name, Scheduled scheduled, JobHandler handler) {
      return jobAdd(name, scheduled, handler, null);
    }

    @Override
    public JobHolder jobAdd(String name, Scheduled scheduled, JobHandler handler, Map<String, String> data) {
      final JobHolder holder = jobMap.computeIfAbsent(name, n -> new JobHolder(this, n, scheduled, handler));
      if (started) {
        // AbstractJobManager: isStarted 后 jobAdd 直接 jobStart, 不看 enable
        running.add(name);
      }
      return holder;
    }

    @Override
    public boolean jobExists(String name) {
      return jobMap.containsKey(name);
    }

    @Override
    public JobHolder jobGet(String name) {
      return jobMap.get(name);
    }

    @Override
    public Map<String, JobHolder> jobGetAll() {
      // 与引擎一致: 返回底层 map 的只读活视图
      return Collections.unmodifiableMap(jobMap);
    }

    @Override
    public void jobRemove(String name) {
      jobMap.remove(name);
      running.remove(name);
    }

    @Override
    public void jobStart(String name, Map<String, String> data) {
      // 引擎对未注册名字静默 no-op
      if (jobMap.containsKey(name)) {
        running.add(name);
      }
    }

    @Override
    public void jobStop(String name) {
      if (jobMap.containsKey(name)) {
        running.remove(name);
      }
    }

    @Override
    public boolean isStarted() {
      return started;
    }

    @Override
    public void start() {
    }
  }

  /** 事务边界假件: begin/commit/rollback 控制 afterCommit 的时机 */
  private static final class FakeTransactionScope implements TransactionScope {
    private final List<Runnable> pending = new ArrayList<>();
    private boolean active;

    FakeTransactionScope(final boolean active) {
      this.active = active;
    }

    @Override
    public boolean active() {
      return active;
    }

    @Override
    public void afterCommit(final Runnable action) {
      if (!active) {
        throw new IllegalStateException("no transaction");
      }
      pending.add(action);
    }

    void begin() {
      active = true;
    }

    void commit() {
      active = false;
      pending.forEach(Runnable::run);
      pending.clear();
    }

    void rollback() {
      active = false;
      pending.clear();
    }

    int pendingCount() {
      return pending.size();
    }
  }

  private static JobBinding binding(final FakeJobManager manager) {
    return new JobBinding(manager, new FakeTransactionScope(false));
  }

  private static SysJob job(final String name, final String status) {
    return job(name, status, "0/20 * * * * ?");
  }

  private static SysJob job(final String name, final String status, final String cron) {
    final SysJob job = new SysJob();
    job.setJobName(name);
    job.setCronExpression(cron);
    job.setStatus(status);
    return job;
  }

  @Test
  @DisplayName("运行期 bind 暂停任务: 注册后立即停掉, 不随 jobAdd 自动开跑")
  void bindPausedJobWhileRunningStopsImmediately() {
    final FakeJobManager manager = new FakeJobManager();
    manager.startEngine();
    final JobBinding binding = binding(manager);

    binding.bind(job("paused", ScheduleConstants.Status.PAUSE.getValue()));

    assertTrue(manager.jobExists("paused"), "暂停任务应已注册(供后续恢复)");
    assertFalse(manager.running.contains("paused"), "暂停任务不应处于运行态");
    assertFalse(manager.jobGet("paused").getScheduled().enable(), "enable 应为 false");
  }

  @Test
  @DisplayName("运行期 bind 正常任务: 注册即运行")
  void bindNormalJobWhileRunningKeepsRunning() {
    final FakeJobManager manager = new FakeJobManager();
    manager.startEngine();
    final JobBinding binding = binding(manager);

    binding.bind(job("active", ScheduleConstants.Status.NORMAL.getValue()));

    assertTrue(manager.running.contains("active"));
    assertTrue(manager.jobGet("active").getScheduled().enable());
  }

  @Test
  @DisplayName("同键重复 bind: 旧 holder 被移除, 新 cron 生效")
  void bindSameNameReplacesOldHolder() {
    final FakeJobManager manager = new FakeJobManager();
    manager.startEngine();
    final JobBinding binding = binding(manager);

    binding.bind(job("dup", ScheduleConstants.Status.NORMAL.getValue(), "0/20 * * * * ?"));
    final JobHandler firstHandler = manager.jobGet("dup").getHandler();
    binding.bind(job("dup", ScheduleConstants.Status.NORMAL.getValue(), "0/5 * * * * ?"));

    assertEquals(1, manager.jobGetAll().size(), "同名只应留一个 holder");
    assertEquals("0/5 * * * * ?", manager.jobGet("dup").getScheduled().cron(),
      "holder 应被换成新的 ScheduledAnno, 而不是复用旧的");
    assertNotSame(firstHandler, manager.jobGet("dup").getHandler(), "handler 也应换成新注册的那个");
  }

  @Test
  @DisplayName("启动期 bind 暂停任务: 只注册不启动, enable 留给引擎 postStart 读取")
  void bindPausedJobBeforeEngineStartDoesNotRun() {
    final FakeJobManager manager = new FakeJobManager();
    final JobBinding binding = binding(manager);

    binding.bind(job("paused", ScheduleConstants.Status.PAUSE.getValue()));
    manager.startEngine();

    assertTrue(manager.jobExists("paused"));
    assertFalse(manager.running.contains("paused"));
    assertFalse(manager.jobGet("paused").getScheduled().enable());
  }

  @Test
  @DisplayName("triggerNow 走 JobHolder.handle 的拦截器链")
  void triggerNowRoutesThroughInterceptorChain() throws Throwable {
    final FakeJobManager manager = new FakeJobManager();
    final List<String> seen = new ArrayList<>();
    manager.addJobInterceptor(0, (job, handler) -> {
      seen.add(job.getName());
      // 真实 handler 会反射调用业务 bean, 纯内存环境到不了那一步, 吞掉即可
      try {
        handler.handle(job.getContext());
      } catch (Throwable ignored) {
      }
    });
    final JobBinding binding = binding(manager);

    binding.bind(job("manual", ScheduleConstants.Status.PAUSE.getValue()));
    binding.triggerNow("manual");

    assertEquals(List.of("manual"), seen, "手动执行应经过注册的拦截器");
  }

  @Test
  @DisplayName("事务内 bind: 提交前不动引擎, 提交后才注册")
  void bindWaitsForCommit() {
    final FakeJobManager manager = new FakeJobManager();
    manager.startEngine();
    final FakeTransactionScope scope = new FakeTransactionScope(true);
    final JobBinding binding = new JobBinding(manager, scope);

    binding.bind(job("deferred", ScheduleConstants.Status.NORMAL.getValue()));

    assertFalse(manager.jobExists("deferred"), "提交前不应动引擎");
    assertEquals(1, scope.pendingCount());
    scope.commit();

    assertTrue(manager.jobExists("deferred"), "提交后才注册");
    assertTrue(manager.running.contains("deferred"));
  }

  @Test
  @DisplayName("事务回滚: 引擎保持原样")
  void rollbackLeavesEngineUntouched() {
    final FakeJobManager manager = new FakeJobManager();
    manager.startEngine();
    final FakeTransactionScope scope = new FakeTransactionScope(true);
    final JobBinding binding = new JobBinding(manager, scope);

    binding.bind(job("rolled-back", ScheduleConstants.Status.NORMAL.getValue()));
    scope.rollback();

    assertFalse(manager.jobExists("rolled-back"), "回滚后不应有绑定");
    assertTrue(manager.jobGetAll().isEmpty());
  }

  @Test
  @DisplayName("事务内 stop: 漂移在提交前抛出, 提交后才停引擎")
  void stopWaitsForCommitAndFailsFastOnDrift() {
    final FakeJobManager manager = new FakeJobManager();
    manager.startEngine();
    final FakeTransactionScope scope = new FakeTransactionScope(false);
    final JobBinding binding = new JobBinding(manager, scope);
    binding.bind(job("active", ScheduleConstants.Status.NORMAL.getValue()));

    scope.begin();
    binding.stop("active");
    assertTrue(manager.running.contains("active"), "提交前不应停掉");
    scope.commit();
    assertFalse(manager.running.contains("active"), "提交后才停掉");

    scope.begin();
    assertThrows(ServiceException.class, () -> binding.stop("ghost"), "未注册在提交前抛出");
    assertEquals(0, scope.pendingCount());
  }

  @Test
  @DisplayName("事务内 triggerNow: 提交前不执行, 提交后才走拦截器链")
  void triggerNowWaitsForCommit() throws Throwable {
    final FakeJobManager manager = new FakeJobManager();
    final List<String> seen = new ArrayList<>();
    manager.addJobInterceptor(0, (job, handler) -> {
      seen.add(job.getName());
      try {
        handler.handle(job.getContext());
      } catch (Throwable ignored) {
      }
    });
    final FakeTransactionScope scope = new FakeTransactionScope(false);
    final JobBinding binding = new JobBinding(manager, scope);
    binding.bind(job("manual", ScheduleConstants.Status.PAUSE.getValue()));

    scope.begin();
    binding.triggerNow("manual");
    assertTrue(seen.isEmpty(), "提交前不应执行");

    scope.commit();
    assertEquals(List.of("manual"), seen, "提交后才执行");
  }

  @Test
  @DisplayName("start/stop/triggerNow 遇未注册名字抛业务异常, 暴出库与引擎漂移")
  void unboundNameThrows() {
    final JobBinding binding = binding(new FakeJobManager());

    assertThrows(ServiceException.class, () -> binding.start("ghost"));
    assertThrows(ServiceException.class, () -> binding.stop("ghost"));
    assertThrows(ServiceException.class, () -> binding.triggerNow("ghost"));
  }

  @Test
  @DisplayName("unbind 未注册名字幂等不抛")
  void unbindUnknownNameIsIdempotent() {
    final JobBinding binding = binding(new FakeJobManager());

    assertDoesNotThrow(() -> binding.unbind("ghost"));
  }

  @Test
  @DisplayName("clearAll 在活视图上删多个任务不抛 ConcurrentModificationException")
  void clearAllRemovesEveryJobWithoutCme() {
    final FakeJobManager manager = new FakeJobManager();
    manager.jobAdd("a", new ScheduledAnno(), ctx -> {
    });
    manager.jobAdd("b", new ScheduledAnno(), ctx -> {
    });
    manager.jobAdd("c", new ScheduledAnno(), ctx -> {
    });
    final JobBinding binding = binding(manager);

    binding.clearAll();

    assertTrue(manager.jobGetAll().isEmpty());
  }
}
