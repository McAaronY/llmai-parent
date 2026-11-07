package com.yangyun.llmai.common.web;

import lombok.Data;

import java.util.List;

/**
 * 通用分页响应载荷。
 *
 * <p>放在 {@code Result.data} 内部，序列化后形如：</p>
 *
 * <pre>
 * {
 *   "code": 200,
 *   "message": "ok",
 *   "data": {
 *     "records": [ ... ],
 *     "total": 100,
 *     "current": 1,
 *     "size": 20,
 *     "pages": 5
 *   }
 * }
 * </pre>
 *
 * <p>字段名与 MyBatis-Plus 的 {@code IPage} 保持一致（{@code records}/{@code total}/
 * {@code current}/{@code size}/{@code pages}），转换由
 * {@code com.yangyun.llmai.common.db.PageQuery#toPageResult(IPage, Function)} 完成。</p>
 *
 * @param <T> 单条记录类型
 */
@Data
public class PageResult<T> {

    /** 当前页数据。 */
    private List<T> records;

    /** 总记录数。 */
    private long total;

    /** 当前页码，从 1 开始。 */
    private long current;

    /** 每页条数。 */
    private long size;

    /** 总页数。 */
    private long pages;
}
