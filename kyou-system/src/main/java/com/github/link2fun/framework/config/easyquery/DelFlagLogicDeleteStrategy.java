package com.github.link2fun.framework.config.easyquery;

import com.easy.query.core.basic.extension.logicdel.LogicDeleteBuilder;
import com.easy.query.core.basic.extension.logicdel.abstraction.AbstractLogicDeleteStrategy;
import com.easy.query.core.expression.lambda.SQLActionExpression1;
import com.easy.query.core.expression.parser.core.base.ColumnSetter;
import com.easy.query.core.expression.parser.core.base.WherePredicate;
import com.github.link2fun.support.constant.LogicDeleteConstants;
import org.noear.solon.annotation.Component;

/** del_flag 逻辑删除策略: 0 存在, 2 删除; 由实体字段上的 @LogicDelete 按名启用 */
@Component
public class DelFlagLogicDeleteStrategy extends AbstractLogicDeleteStrategy {

  @Override
  public String getStrategy() {
    return LogicDeleteConstants.STRATEGY_DEL_FLAG;
  }

  @Override
  protected SQLActionExpression1<WherePredicate<Object>> getPredicateFilterExpression(
    final LogicDeleteBuilder builder, final String propertyName) {
    return where -> where.eq(propertyName, LogicDeleteConstants.NOT_DELETED);
  }

  @Override
  protected SQLActionExpression1<ColumnSetter<Object>> getDeletedSQLExpression(
    final LogicDeleteBuilder builder, final String propertyName) {
    return setter -> setter.set(propertyName, LogicDeleteConstants.DELETED);
  }
}
