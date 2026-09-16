package com.yangyun.llmai.common.db.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 博客文章表 blogs。
 *
 * <p>由用户使用 Markdown 格式发布，可被编辑/删除（限作者本人），
 * 其他登录用户可对其发表评论（见 {@link BlogCommentEntity}）。</p>
 */
@Data
@TableName("blogs")
public class BlogEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 作者 ID（关联 users.id，逻辑外键）。 */
    private Long authorId;

    /** 文章标题。 */
    private String title;

    /** 列表页摘要，可由前端从正文截取或由作者手动填写。 */
    private String summary;

    /** Markdown 原文。 */
    private String contentMd;

    /**
     * 状态：{@code draft} 草稿、{@code published} 已发布。
     * 仅 published 出现在公开列表中。
     */
    private String status;

    /** 浏览数。 */
    private Integer viewCount;

    /** 标签，逗号分隔存储（最简实现，避免再开 tags 关联表）。 */
    private String tags;
    
    @TableField(exist = false)
    private Integer commentCount;

    private Date createdAt;

    private Date updatedAt;

    private Date publishedAt;
}
