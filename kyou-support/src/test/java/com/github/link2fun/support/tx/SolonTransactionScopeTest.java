package com.github.link2fun.support.tx;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.noear.solon.SolonBareApp;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.data.tran.TranUtils;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 事务边界: 提交回调内必须挂起当前事务, 否则库操作会复用已提交的连接
 */
class SolonTransactionScopeTest {

  @BeforeAll
  static void installSolon() {
    SolonBareApp.install();
  }

  /** 取事务注解用的空方法 */
  @Transaction
  private void transactionalProbe() {
  }

  @Test
  @DisplayName("afterCommit 注册时立即返回, 提交后才执行, 回调内无当前事务")
  void afterCommitDefersUntilCommit() throws Throwable {
    final Transaction meta = SolonTransactionScopeTest.class
      .getDeclaredMethod("transactionalProbe")
      .getAnnotation(Transaction.class);
    final boolean[] registeredInTrans = {false};
    final boolean[] executed = {false};
    final boolean[] callbackInTrans = {true};

    TranUtils.execute(meta, () -> {
      registeredInTrans[0] = TranUtils.inTrans();
      SolonTransactionScope.INSTANCE.afterCommit(() -> {
        executed[0] = true;
        callbackInTrans[0] = TranUtils.inTrans();
      });
      assertFalse(executed[0], "注册时不应执行");
    });

    assertTrue(registeredInTrans[0], "注册时应处于事务中");
    assertTrue(executed[0], "提交后应执行回调");
    assertFalse(callbackInTrans[0], "回调内事务应已挂起");
  }

  @Test
  @DisplayName("无事务时 afterCommit 抛 IllegalStateException")
  void afterCommitWithoutTransactionThrows() {
    assertThrows(IllegalStateException.class,
      () -> SolonTransactionScope.INSTANCE.afterCommit(() -> {
      }));
  }
}
