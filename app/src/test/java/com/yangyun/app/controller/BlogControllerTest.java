package com.yangyun.app.controller;

import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.file.blog.BlogDtos;
import com.yangyun.llmai.file.blog.BlogService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BlogController（位于 app 模块）单元测试。
 *
 * <p>关注点：</p>
 * <ul>
 *   <li>登录态下，user_id claim 正确传入 BlogService；</li>
 *   <li>未登录（匿名）下，控制器拒绝调用 Service；</li>
 *   <li>公开接口（list / detail / comments）无需登录，可直接调用 Service；</li>
 *   <li>user_id 为非数字字符串时给出 401。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class BlogControllerTest {

    private static final Long USER_ID = 100L;

    @Mock
    private BlogService blogService;

    @InjectMocks
    private BlogController blogController;

    @BeforeEach
    void setUp() {
        // 默认无 Security 上下文；具体用例按需覆盖
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ============================================================
    //  公共接口
    // ============================================================

    @Test
    @DisplayName("公开列表：未登录也能直接走 Service")
    void listAnonymous() {
        when(blogService.listPublishedBlogs(1, 20, null, null, null))
                .thenReturn(new BlogDtos.PageResult<>(java.util.List.of(), 0, 1, 20));

        var resp = blogController.list(1, 20, null, null, null);

        assertThat(resp.getCode()).isEqualTo(200);
        verify(blogService).listPublishedBlogs(1, 20, null, null, null);
    }

    @Test
    @DisplayName("公开详情：未登录也能访问")
    void detailAnonymous() {
        when(blogService.getPublishedBlog(1L)).thenReturn(null);

        blogController.detail(1L);

        verify(blogService).getPublishedBlog(1L);
    }

    @Test
    @DisplayName("评论列表：未登录也能访问")
    void commentsAnonymous() {
        when(blogService.listComments(1L)).thenReturn(java.util.List.of());

        blogController.comments(1L);

        verify(blogService).listComments(1L);
    }

    // ============================================================
    //  写接口：必须登录
    // ============================================================

    @Test
    @DisplayName("创建博客：匿名被 401 拒绝，不调 Service")
    void createAnonymous() {
        BlogDtos.CreateBlogRequest req = new BlogDtos.CreateBlogRequest("t", null, "c", null, null);
        assertThatThrownBy(() -> blogController.create(req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请先登录");
        verify(blogService, never()).createBlog(anyLong(), any());
    }

    @Test
    @DisplayName("创建博客：JWT 上下文 user_id=100 → 调用 Service 时传入 100L")
    void createWithAuth() {
        setJwt(USER_ID, "alice");
        when(blogService.createBlog(eq(USER_ID), any(BlogDtos.CreateBlogRequest.class)))
                .thenReturn(99L);

        BlogDtos.CreateBlogRequest req = new BlogDtos.CreateBlogRequest("t", null, "c", null, null);
        var resp = blogController.create(req);

        // data 形如 { "id": 99L }，整体包在 Result 里
        assertThat(resp.getCode()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> data = (java.util.Map<String, Object>) resp.getData();
        assertThat(data).containsEntry("id", 99L);
        verify(blogService).createBlog(eq(USER_ID), any(BlogDtos.CreateBlogRequest.class));
    }

    @Test
    @DisplayName("编辑博客：传入路径 id + 当前 userId")
    void updateWithAuth() {
        setJwt(USER_ID, "alice");
        BlogDtos.UpdateBlogRequest req = new BlogDtos.UpdateBlogRequest("新", null, null, null, null);
        var resp = blogController.update(1L, req);

        assertThat(resp.getCode()).isEqualTo(200);
        verify(blogService).updateBlog(USER_ID, 1L, req);
    }

    @Test
    @DisplayName("删除博客：未登录被 401 拒绝")
    void deleteAnonymous() {
        assertThatThrownBy(() -> blogController.delete(1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请先登录");
        verify(blogService, never()).deleteBlog(anyLong(), anyLong());
    }

    @Test
    @DisplayName("添加评论：登录后传入 userId")
    void addCommentWithAuth() {
        setJwt(USER_ID, "alice");
        when(blogService.addComment(eq(USER_ID), eq(1L), any(BlogDtos.CreateCommentRequest.class)))
                .thenReturn(7L);

        var resp = blogController.addComment(1L, new BlogDtos.CreateCommentRequest("好看"));
        assertThat(resp.getCode()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> data = (java.util.Map<String, Object>) resp.getData();
        assertThat(data).containsEntry("id", 7L);
        verify(blogService).addComment(USER_ID, 1L, new BlogDtos.CreateCommentRequest("好看"));
    }

    @Test
    @DisplayName("删除评论：未登录被 401 拒绝")
    void deleteCommentAnonymous() {
        assertThatThrownBy(() -> blogController.deleteComment(1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请先登录");
        verify(blogService, never()).deleteComment(anyLong(), anyLong());
    }

    // ============================================================
    //  异常：token 缺少合法 user_id
    // ============================================================

    @Test
    @DisplayName("user_id claim 是非数字字符串 → 401")
    void nonNumericUserId() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "HS256")
                .claim("user_id", "not-a-number")
                .claim("username", "alice")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        var auth = new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(
                jwt, AuthorityUtils.createAuthorityList("ROLE_USER"));
        SecurityContextHolder.getContext().setAuthentication(auth);

        assertThatThrownBy(() -> blogController.create(
                new BlogDtos.CreateBlogRequest("t", null, "c", null, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("user_id");
        verify(blogService, never()).createBlog(anyLong(), any());
    }

    // ============================================================
    //  工具
    // ============================================================

    private static void setJwt(Long userId, String username) {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "HS256")
                .claim("user_id", userId)
                .claim("username", username)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        var auth = new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(
                jwt, AuthorityUtils.createAuthorityList("ROLE_USER"));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private static <T> T eq(T value) {
        return org.mockito.ArgumentMatchers.eq(value);
    }
}
