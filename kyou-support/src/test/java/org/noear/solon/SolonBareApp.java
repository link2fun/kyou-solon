package org.noear.solon;

import org.noear.solon.core.util.MultiMap;

/**
 * 测试用裸应用: 只建全局上下文, 不启动插件, 供依赖 Solon.context() 的静态初始化使用。
 */
public final class SolonBareApp {

  private SolonBareApp() {
  }

  /** 幂等安装; 已有应用时保持原样 */
  public static void install() {
    if (Solon.app() != null) {
      return;
    }
    try {
      Solon.appSet(new SolonApp(SolonBareApp.class, new MultiMap<>()));
    } catch (Exception e) {
      throw new IllegalStateException("无法创建 Solon 测试上下文", e);
    }
  }
}
