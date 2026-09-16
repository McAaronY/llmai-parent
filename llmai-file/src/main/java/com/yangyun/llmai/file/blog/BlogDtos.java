package com.yangyun.llmai.file.blog;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Date;
import java.util.List;

/**
 * 博客模块的请求/响应 DTO 集合（以 record 形式集中管理）。
 */
public final class BlogDtos {

    private BlogDtos() {
    }

    /** 创建博客请求。 */
    public record CreateBlogRequest(
            @NotBlank(message = "title 必填")
            @Size(max = 255, message = "title 长度不能超过 255")
            String title,

            @Size(max = 2000, message = "summary 长度不能超过 2000")
            String summary,

            @NotBlank(message = "contentMd 必填")
            String contentMd,

            /** 可选，逗号分隔字符串；服务端不强制格式。 */
            String tags,

            /** 可选：{@code true} 直接发布；{@code false/null} 保持草稿。 */
            Boolean publish
    ) {
    }

    /** 编辑博客请求：全部字段可选，未传则不更新。 */
    public record UpdateBlogRequest(
            @Size(max = 255, message = "title 长度不能超过 255")
            String title,

            @Size(max = 2000, message = "summary 长度不能超过 2000")
            String summary,

            String contentMd,

            String tags,

            /** 切换发布状态。{@code true}=发布，{@code false}=撤回为草稿。 */
            Boolean published
    ) {
    }

    /** 列表条目（不含正文）。 */
    public record BlogListItem(
            Long id,
            Long authorId,
            String authorName,
            String title,
            String summary,
            String status,
            Integer viewCount,
            Integer commentCount,
            String tags,
            Date createdAt,
            Date updatedAt,
            Date publishedAt
    ) {
    }

    /** 分页响应。 */
    public record PageResult<T>(List<T> items, long total, int page, int pageSize) {
    }

    /** 博客详情（包含正文）。 */
    public record BlogDetail(
            Long id,
            Long authorId,
            String authorName,
            String title,
            String summary,
            String contentMd,
            String status,
            Integer viewCount,
            String tags,
            Date createdAt,
            Date updatedAt,
            Date publishedAt
    ) {
    }

    /** 添加评论请求。 */
    public record CreateCommentRequest(
            @NotBlank(message = "评论内容不能为空")
            @Size(max = 2000, message = "评论内容长度不能超过 2000")
            String content
    ) {
    }

    /** 评论响应。 */
    public record CommentItem(
            Long id,
            Long blogId,
            Long authorId,
            String authorName,
            String content,
            Date createdAt
    ) {
    }
}
