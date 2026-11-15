package com.github.link2fun.generator.domain.vo;

import com.github.link2fun.generator.domain.GenTable;
import com.github.link2fun.generator.domain.GenTableColumn;
import com.github.link2fun.support.core.domain.Resp;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * 代码生成编辑页响应: 表详情、字段列表与可选表
 */
@Getter
@Setter
public class GenTableDetailResponse extends Resp<GenTableDetailResponse.Payload> {

  /** 编辑页三件套: 表详情(info)、字段列表(rows)、可选表(tables) */
  @Getter
  @Setter
  public static class Payload {

    /** 表详情 */
    private GenTable info;

    /** 表字段列表 */
    private List<GenTableColumn> rows;

    /** 全部可选表 */
    private List<GenTable> tables;
  }
}
