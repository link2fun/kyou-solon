package com.github.link2fun.schedule.modular.job.engine;

import com.github.link2fun.schedule.constant.ScheduleConstants;
import com.github.link2fun.schedule.modular.job.model.SysJob;
import com.github.link2fun.schedule.util.JobInvokeUtil;
import com.github.link2fun.support.exception.ServiceException;
import com.github.link2fun.support.tx.SolonTransactionScope;
import com.github.link2fun.support.tx.TransactionScope;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.scheduled.JobHolder;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;

import java.util.ArrayList;
import java.util.Objects;

/**
 * 调度绑定
 */
@Slf4j
@Component
public class JobBinding {

  @Inject
  private IJobManager jobManager;

  private TransactionScope transactionScope = SolonTransactionScope.INSTANCE;

  public JobBinding() {
  }

  JobBinding(final IJobManager jobManager, final TransactionScope transactionScope) {
    this.jobManager = jobManager;
    this.transactionScope = transactionScope;
  }

  /** 按任务行注册; 同名先移除再注册(引擎同名复用旧 holder, 新 cron 与 handler 会被丢弃), 暂停任务注册后立即停掉(运行期 jobAdd 无条件启动) */
  public void bind(final SysJob job) {
    executeAfterCommit("注册", job.getJobName(), () -> doBind(job));
  }

  /** 幂等解绑: 键不在引擎里也不报错, 供重新绑定与删除自愈 */
  public void unbind(final String jobName) {
    executeAfterCommit("解绑", jobName, () -> jobManager.jobRemove(jobName));
  }

  /** 启动已注册任务, 未注册说明库与引擎漂移; 漂移在提交前抛出, 库随事务回滚 */
  public void start(final String jobName) {
    requireBound(jobName);
    executeAfterCommit("启动", jobName, () -> jobManager.jobStart(jobName, null));
  }

  /** 停止已注册任务, 未注册说明库与引擎漂移; 漂移在提交前抛出, 库随事务回滚 */
  public void stop(final String jobName) {
    requireBound(jobName);
    executeAfterCommit("停止", jobName, () -> jobManager.jobStop(jobName));
  }

  /** 立即执行一次: 事务内等提交后执行, 避免任务复用请求事务; 计时与日志由 JobInterceptorImpl 统一记录 */
  public void triggerNow(final String jobName) throws Throwable {
    final JobHolder holder = jobManager.jobGet(jobName);
    if (Objects.isNull(holder)) {
      throw unbound(jobName);
    }
    final Context context = Context.current();
    if (transactionScope.active()) {
      try {
        transactionScope.afterCommit(() -> invokeLater(holder, jobName, context));
        return;
      } catch (IllegalStateException e) {
        log.warn("[定时任务] 事务已结束, 改为立即执行: jobName={}", jobName);
      }
    }
    holder.handle(context);
  }

  /** 清空引擎里已注册的全部任务 */
  public void clearAll() {
    for (final String name : new ArrayList<>(jobManager.jobGetAll().keySet())) {
      jobManager.jobRemove(name);
    }
  }

  /** 注册任务, 并抵消引擎运行期 jobAdd 的无条件启动 */
  private void doBind(final SysJob job) {
    final String key = job.getJobName();
    if (jobManager.jobExists(key)) {
      // AbstractJobManager.jobAdd 同键时复用旧 holder, 新 handler 会被静默丢弃
      jobManager.jobRemove(key);
    }
    final boolean enabled = Objects.equals(job.getStatus(), ScheduleConstants.Status.NORMAL.getValue());
    jobManager.jobAdd(key, new ScheduledAnno()
      .cron(job.getCronExpression())
      .enable(enabled), ctx -> {
      log.info("定时任务执行: name={}, group={}", job.getJobName(), job.getJobGroup());
      JobInvokeUtil.invokeMethod(job);
      log.info("定时任务执行完成: name={}, group={}", job.getJobName(), job.getJobGroup());
    });
    if (!enabled) {
      // 引擎未 started 时这里是安全空操作; 运行期则抵消 jobAdd 的自动启动
      jobManager.jobStop(key);
    }
  }

  /** 事务内注册提交后执行, 无事务立即执行; 提交后失败只记日志, 由重启 init() 对账 */
  private void executeAfterCommit(final String action, final String jobName, final Runnable effect) {
    if (transactionScope.active()) {
      try {
        transactionScope.afterCommit(() -> runSafely(action, jobName, effect));
        return;
      } catch (IllegalStateException e) {
        log.warn("[定时任务] 事务已结束, 改为立即执行: action={}, jobName={}", action, jobName);
      }
    }
    effect.run();
  }

  /** 提交后动作的异常兜底: Solon 会吞掉 afterCommit 监听器异常 */
  private void runSafely(final String action, final String jobName, final Runnable effect) {
    try {
      effect.run();
    } catch (Exception e) {
      log.error("[定时任务] 提交后{}失败, 需重启或重新编辑该任务对账: jobName={}", action, jobName, e);
    }
  }

  /** 提交后立即执行一次, 异常记日志 */
  private void invokeLater(final JobHolder holder, final String jobName, final Context context) {
    try {
      holder.handle(context);
    } catch (Throwable e) {
      log.error("[定时任务] 提交后立即执行失败: jobName={}", jobName, e);
    }
  }

  private void requireBound(final String jobName) {
    if (!jobManager.jobExists(jobName)) {
      throw unbound(jobName);
    }
  }

  private ServiceException unbound(final String jobName) {
    return new ServiceException("定时任务'" + jobName + "'未注册到调度引擎, 库与引擎不一致, 请重启应用或重新编辑该任务");
  }
}
