package com.github.link2fun.support.tx;

import org.noear.solon.data.tran.TranListener;
import org.noear.solon.data.tran.TranManager;
import org.noear.solon.data.tran.TranUtils;

/**
 * TransactionScope 的 Solon 实现: 处于事务中时把动作挂到 afterCommit。
 */
public final class SolonTransactionScope implements TransactionScope {

  public static final SolonTransactionScope INSTANCE = new SolonTransactionScope();

  private SolonTransactionScope() {
  }

  /** 当前线程是否处于事务中 */
  @Override
  public boolean active() {
    return TranUtils.inTrans();
  }

  /** 注册提交后执行; 无事务时抛 IllegalStateException */
  @Override
  public void afterCommit(final Runnable action) {
    TranUtils.listen(commitListener(action));
  }

  /** 提交回调: Solon 在事务作用域内回调, 此时连接已提交未关闭; 不挂起会复用它, 回调里的写库随连接归还回滚 */
  static TranListener commitListener(final Runnable action) {
    return new TranListener() {
      @Override
      public void afterCommit() {
        TranManager.with(null, action::run);
      }
    };
  }
}
