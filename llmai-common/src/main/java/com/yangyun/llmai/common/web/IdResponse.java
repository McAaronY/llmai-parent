package com.yangyun.llmai.common.web;

/**
 * 创建类接口统一返回的「新记录 ID」载荷。
 *
 * <p>原来各 Controller 用 {@code Resp.ok(Map.of("id", id))} 手工拼 Map，
 * 违反 AGENTS.md §4.3（禁止 {@code Result<Map<String, Object>>} 当返回类型）。
 * 本类保持序列化后 {@code data.id} 结构不变，仅把返回类型收敛为强类型
 * {@link Result}<{@link IdResponse}>，前端解析路径无需改动。</p>
 *
 * @param id 新建记录的数据库主键
 */
public record IdResponse(Long id) {

    /** 快捷构造：{@code Resp.ok(IdResponse.of(id))}。 */
    public static IdResponse of(Long id) {
        return new IdResponse(id);
    }
}