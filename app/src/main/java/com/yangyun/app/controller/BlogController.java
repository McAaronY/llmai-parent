package com.yangyun.app.controller;

import com.yangyun.app.security.SecurityUtils;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.file.blog.BlogDtos;
import com.yangyun.llmai.file.blog.BlogService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 博客 REST 接口（web 层，对接 {@link BlogService}）。
 *
 * <p>路径前缀 {@code /api/blog}：与需求文档 6.2 节保持语义一致，但本模块
 * 调整了权限模型——所有登录用户均可发布/编辑/删除自己的博客（"用户原创内容"语义），
 * 任意登录用户均可对博客发表评论；与文档中"admin 才能发布"的差异请见
 * {@code docs/requirements.md} 演进路径说明（M1 阶段由用户驱动实现）。</p>
 *
 * <p>当前用户 ID 通过 {@link SecurityUtils} 复用项目现有 JWT 鉴权上下文获取，
 * 未登录访问受保护接口由 {@code SecurityConfig} 拦截返回 401。</p>
 *
 * <p><b>响应格式：</b>所有接口统一返回 {@link Result}（参见 {@link Resp}）。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/blog")
@RequiredArgsConstructor
public class BlogController {

    private final BlogService blogService;

    // ============================================================
    //  公共：未登录也可访问（已通过 SecurityConfig 白名单放行）
    // ============================================================

    @GetMapping("/posts")
    public Result<BlogDtos.PageResult<BlogDtos.BlogListItem>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String tag,
            @RequestParam(required = false) Long author,
            @RequestParam(required = false) String q) {
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(pageSize, 1), BlogService.MAX_PAGE_SIZE);
        return Resp.ok(blogService.listPublishedBlogs(p, s, tag, author, q));
    }

    @GetMapping("/posts/{id}")
    public Result<BlogDtos.BlogDetail> detail(@PathVariable("id") Long id) {
        return Resp.ok(blogService.getPublishedBlog(id));
    }

    @GetMapping("/posts/{id}/comments")
    public Result<List<BlogDtos.CommentItem>> comments(@PathVariable("id") Long id) {
        return Resp.ok(blogService.listComments(id));
    }

    // ============================================================
    //  需登录：发布/编辑/删除博客
    // ============================================================

    @PostMapping("/posts")
    public Result<IdResponse> create(@Valid @RequestBody BlogDtos.CreateBlogRequest req) {
        Long uid = currentUserId();
        Long id = blogService.createBlog(uid, req);
        return Resp.ok(IdResponse.of(id));
    }

    @PatchMapping("/posts/{id}")
    public Result<Void> update(@PathVariable("id") Long id,
                               @Valid @RequestBody BlogDtos.UpdateBlogRequest req) {
        Long uid = currentUserId();
        blogService.updateBlog(uid, id, req);
        return Resp.okMsg("ok");
    }

    @DeleteMapping("/posts/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        Long uid = currentUserId();
        blogService.deleteBlog(uid, id);
        return Resp.okMsg("ok");
    }

    @GetMapping("/me/posts")
    public Result<BlogDtos.PageResult<BlogDtos.BlogListItem>> myPosts(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        Long uid = currentUserId();
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(pageSize, 1), BlogService.MAX_PAGE_SIZE);
        return Resp.ok(blogService.listMyBlogs(uid, p, s));
    }

    // ============================================================
    //  需登录：评论
    // ============================================================

    @PostMapping("/posts/{id}/comments")
    public Result<IdResponse> addComment(@PathVariable("id") Long id,
                                                  @Valid @RequestBody BlogDtos.CreateCommentRequest req) {
        Long uid = currentUserId();
        Long cid = blogService.addComment(uid, id, req);
        return Resp.ok(IdResponse.of(cid));
    }

    @DeleteMapping("/comments/{id}")
    public Result<Void> deleteComment(@PathVariable("id") Long id) {
        Long uid = currentUserId();
        blogService.deleteComment(uid, id);
        return Resp.okMsg("ok");
    }

    // ============================================================
    //  工具
    // ============================================================

    /**
     * 解析当前登录用户 ID。
     *
     * <p>{@code SecurityConfig} 已保证调用本方法时已通过 JWT 鉴权并
     * 写入 {@link SecurityContextHolder}；此处再把 String 类型的
     * user_id claim 转成 Long 供 Service 层使用。</p>
     */
    private Long currentUserId() {
        String uidStr = SecurityUtils.getCurrentUserId();
        if (uidStr == null || "anonymous".equals(uidStr)) {
            throw new BusinessException(401, "请先登录");
        }
        try {
            return Long.parseLong(uidStr);
        } catch (NumberFormatException e) {
            log.warn("user_id claim 不是合法数字: {}", uidStr);
            throw new BusinessException(401, "token 缺少合法的 user_id");
        }
    }
}
