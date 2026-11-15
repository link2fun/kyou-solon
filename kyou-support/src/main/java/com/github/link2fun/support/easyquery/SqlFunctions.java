package com.github.link2fun.support.easyquery;

import cn.hutool.core.util.StrUtil;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.util.EasyProxyParamExpressionUtil;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.proxy.PropTypeColumn;
import com.easy.query.core.proxy.core.Expression;

/**
 * 原生 SQL 片段: 静态函数与表级语句按 easy-query 官方模式统一封装。
 * <p>
 * 函数片段从列表达式取上下文, 列以占位符传入由框架适配表别名, 值走参数绑定。
 */
public final class SqlFunctions {

  private SqlFunctions() {
  }

  /** FIND_IN_SET(value, column): 逗号分隔的列包含给定的数字值 */
  public static void findInSet(final Long value, final PropTypeColumn<String> column) {
    rawFindInSet(value, column);
  }

  /** FIND_IN_SET(value, column): 逗号分隔的列包含给定的字符串值 */
  public static void findInSet(final String value, final PropTypeColumn<String> column) {
    rawFindInSet(value, column);
  }

  /** 清空表(TRUNCATE): 表名取自实体 @Table 注解, 不写死表名字面量 */
  public static void truncate(final EasyEntityQuery entityQuery, final Class<?> entityClass) {
    final Table table = entityClass.getAnnotation(Table.class);
    if (table == null) {
      throw new IllegalStateException("实体缺少 @Table 注解: " + entityClass.getName());
    }
    entityQuery.sqlExecute(StrUtil.format("TRUNCATE TABLE {}", table.value()));
  }

  /** 两个重载的共用实现 */
  private static void rawFindInSet(final Object value, final PropTypeColumn<String> column) {
    final Expression expression = EasyProxyParamExpressionUtil.parseContextExpressionByParameters(column);
    expression.rawSQLCommand("FIND_IN_SET({0}, {1})", value, column);
  }
}
