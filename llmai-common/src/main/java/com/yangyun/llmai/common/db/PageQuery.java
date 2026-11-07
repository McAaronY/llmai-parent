package com.yangyun.llmai.common.db;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.yangyun.llmai.common.web.PageResult;

import java.util.function.Function;

/**
 * 分页参数归一化与结果转换工具。
 *
 * <p>各业务模块的分页接口原先各自复制了“页码下限 1、每页上限 100”的魔法数字
 * 和“逐字段 setter 组装 PageResult”的样板代码。本类把它们收敛到一处，
 * 修改上限时只需改 {@link #MAX_PAGE_SIZE}。</p>
 */
public final class PageQuery {

    /** 默认每页条数，与各 Controller 的 {@code @RequestParam(defaultValue = "20")} 对齐。 */
    public static final int DEFAULT_PAGE_SIZE = 20;

    /** 每页条数上限，防止前端传超大值拉垮数据库。 */
    public static final int MAX_PAGE_SIZE = 100;

    private PageQuery() {
    }

    /**
     * 归一化页码：小于 1 一律按第 1 页。
     *
     * @param page 传入页码
     * @return 可用页码
     */
    public static int normalizePage(int page) {
        return Math.max(page, 1);
    }

    /**
     * 归一化每页条数：小于 1 抬到 1，超过上限压回 {@link #MAX_PAGE_SIZE}。
     *
     * @param pageSize 传入每页条数
     * @return 可用每页条数
     */
    public static int normalizePageSize(int pageSize) {
        return Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
    }

    /**
     * 把 MyBatis-Plus 分页结果转换成对外的 {@link PageResult}。
     *
     * @param page    Mapper 查询结果
     * @param convert 单条记录转换器（Entity → Response）
     * @param <E>     源类型
     * @param <T>     目标类型
     * @return 供接口返回的分页载荷
     */
    public static <E, T> PageResult<T> toPageResult(IPage<E> page, Function<E, T> convert) {
        PageResult<T> result = new PageResult<>();
        result.setRecords(page.getRecords().stream().map(convert).toList());
        result.setTotal(page.getTotal());
        result.setCurrent(page.getCurrent());
        result.setSize(page.getSize());
        result.setPages(page.getPages());
        return result;
    }
}
