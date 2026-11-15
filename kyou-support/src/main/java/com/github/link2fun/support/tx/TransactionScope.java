package com.github.link2fun.support.tx;

/**
 * 事务边界: 查询当前线程是否在事务中, 并注册提交后执行的动作。
 */
public interface TransactionScope {

  /** 当前线程是否处于事务中 */
  boolean active();

  /** 注册提交后执行, 回调内事务已挂起; 无事务时抛 IllegalStateException */
  void afterCommit(Runnable action);
}
