package com.yangyun.llmai.common.db.entity;

import java.util.Date;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 博客评论表 blog_comments。
 *
 * <p>
 * 任意登录用户均可对已发布的博客发表评论；作者可删除自己博客下的任意评论， 评论作者可删除自己的评论。
 * </p>
 */
@Data
@TableName("blog_comments")
public class BlogCommentEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 被评论博客 ID。 */
    private Long blogId;

    /** 评论作者 ID。 */
    private Long authorId;

    /** 评论内容（纯文本，长度受接口校验约束）。 */
    private String content;

    private Date createdAt;
}
