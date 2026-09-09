package com.yangyun.llmai.file.blog;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.entity.BlogCommentEntity;
import com.yangyun.llmai.common.db.entity.BlogEntity;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.db.mapper.BlogCommentMapper;
import com.yangyun.llmai.common.db.mapper.BlogMapper;
import com.yangyun.llmai.common.db.mapper.UserMapper;
import com.yangyun.llmai.common.web.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BlogService 单元测试（覆盖关键权限边界与核心流程）。
 *
 * <p>覆盖：</p>
 * <ul>
 *   <li>创建博客（草稿/直接发布）</li>
 *   <li>编辑权限：非作者被拒绝</li>
 *   <li>删除权限：级联删除评论</li>
 *   <li>公开详情：仅 published 可见、浏览数 +1</li>
 *   <li>评论权限：评论作者与博客作者均可删除</li>
 *   <li>未登录拦截</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class BlogServiceTest {

    private static final Long AUTHOR_ID = 100L;
    private static final Long OTHER_USER_ID = 200L;

    @Mock
    private BlogMapper blogMapper;
    @Mock
    private BlogCommentMapper blogCommentMapper;
    @Mock
    private UserMapper userMapper;

    private BlogService blogService;

    @BeforeEach
    void setUp() {
        blogService = new BlogService(blogMapper, blogCommentMapper, userMapper);
    }

    // ============================================================
    //  创建博客
    // ============================================================

    @Test
    @DisplayName("创建博客：不传 publish 默认草稿")
    void createDraft() {
        BlogDtos.CreateBlogRequest req = new BlogDtos.CreateBlogRequest(
                "标题", "摘要", "# Hello", "java,spring", null);

        // 模拟 MyBatis-Plus 插入后回填 id
        when(blogMapper.insert(any(BlogEntity.class))).thenAnswer(inv -> {
            BlogEntity b = inv.getArgument(0);
            b.setId(42L);
            return 1;
        });

        Long id = blogService.createBlog(AUTHOR_ID, req);

        assertThat(id).isEqualTo(42L);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<BlogEntity> captor = ArgumentCaptor.forClass(BlogEntity.class);
        verify(blogMapper).insert(captor.capture());
        BlogEntity saved = captor.getValue();
        assertThat(saved.getAuthorId()).isEqualTo(AUTHOR_ID);
        assertThat(saved.getTitle()).isEqualTo("标题");
        assertThat(saved.getStatus()).isEqualTo(BlogService.STATUS_DRAFT);
        assertThat(saved.getTags()).isEqualTo("java,spring");
        assertThat(saved.getPublishedAt()).isNull();
    }

    @Test
    @DisplayName("创建博客：publish=true 直接置为已发布并写 publishedAt")
    void createPublished() {
        BlogDtos.CreateBlogRequest req = new BlogDtos.CreateBlogRequest(
                "标题", null, "正文", null, true);
        when(blogMapper.insert(any(BlogEntity.class))).thenAnswer(inv -> {
            BlogEntity b = inv.getArgument(0);
            b.setId(7L);
            return 1;
        });

        Long id = blogService.createBlog(AUTHOR_ID, req);

        assertThat(id).isEqualTo(7L);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<BlogEntity> captor = ArgumentCaptor.forClass(BlogEntity.class);
        verify(blogMapper).insert(captor.capture());
        BlogEntity saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo(BlogService.STATUS_PUBLISHED);
        assertThat(saved.getPublishedAt()).isNotNull();
    }

    @Test
    @DisplayName("未登录创建博客被拒绝")
    void createRequiresLogin() {
        BlogDtos.CreateBlogRequest req = new BlogDtos.CreateBlogRequest("t", null, "c", null, null);
        assertThatThrownBy(() -> blogService.createBlog(null, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请先登录");
        verify(blogMapper, never()).insert(any(BlogEntity.class));
    }

    // ============================================================
    //  编辑博客
    // ============================================================

    @Test
    @DisplayName("编辑博客：作者本人可改任意字段，未传字段保持原值")
    void updateByAuthor() {
        BlogEntity existing = blog(AUTHOR_ID, "原标题", "draft");
        when(blogMapper.selectById(1L)).thenReturn(existing);

        BlogDtos.UpdateBlogRequest req = new BlogDtos.UpdateBlogRequest(
                "新标题", null, "新正文", "tag1,tag2", true);
        blogService.updateBlog(AUTHOR_ID, 1L, req);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<BlogEntity> captor = ArgumentCaptor.forClass(BlogEntity.class);
        verify(blogMapper).updateById(captor.capture());
        BlogEntity upd = captor.getValue();
        assertThat(upd.getTitle()).isEqualTo("新标题");
        assertThat(upd.getContentMd()).isEqualTo("新正文");
        assertThat(upd.getStatus()).isEqualTo(BlogService.STATUS_PUBLISHED);
        assertThat(upd.getPublishedAt()).isNotNull();
    }

    @Test
    @DisplayName("编辑博客：非作者被 403 拒绝")
    void updateForbidden() {
        BlogEntity existing = blog(AUTHOR_ID, "t", "draft");
        when(blogMapper.selectById(1L)).thenReturn(existing);

        BlogDtos.UpdateBlogRequest req = new BlogDtos.UpdateBlogRequest("hacked", null, null, null, null);
        assertThatThrownBy(() -> blogService.updateBlog(OTHER_USER_ID, 1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("作者本人");
        verify(blogMapper, never()).updateById(any(BlogEntity.class));
    }

    @Test
    @DisplayName("编辑博客：博客不存在 404")
    void updateNotFound() {
        when(blogMapper.selectById(99L)).thenReturn(null);
        BlogDtos.UpdateBlogRequest req = new BlogDtos.UpdateBlogRequest("t", null, null, null, null);
        assertThatThrownBy(() -> blogService.updateBlog(AUTHOR_ID, 99L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("博客不存在");
    }

    @Test
    @DisplayName("编辑博客：title 传空字符串被拒绝")
    void updateRejectsBlankTitle() {
        BlogEntity existing = blog(AUTHOR_ID, "t", "draft");
        when(blogMapper.selectById(1L)).thenReturn(existing);

        BlogDtos.UpdateBlogRequest req = new BlogDtos.UpdateBlogRequest(
                "   ", null, null, null, null);
        assertThatThrownBy(() -> blogService.updateBlog(AUTHOR_ID, 1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("title 不能为空");
    }

    // ============================================================
    //  删除博客
    // ============================================================

    @Test
    @DisplayName("删除博客：作者本人可删除并级联删除评论")
    void deleteByAuthorCascades() {
        BlogEntity existing = blog(AUTHOR_ID, "t", "published");
        when(blogMapper.selectById(1L)).thenReturn(existing);

        blogService.deleteBlog(AUTHOR_ID, 1L);

        verify(blogCommentMapper).delete(any(LambdaQueryWrapper.class));
        verify(blogMapper).deleteById(1L);
    }

    @Test
    @DisplayName("删除博客：非作者被 403 拒绝")
    void deleteForbidden() {
        BlogEntity existing = blog(AUTHOR_ID, "t", "published");
        when(blogMapper.selectById(1L)).thenReturn(existing);

        assertThatThrownBy(() -> blogService.deleteBlog(OTHER_USER_ID, 1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("作者本人");
        verify(blogMapper, never()).deleteById(anyLong());
    }

    // ============================================================
    //  公开详情 & 浏览数
    // ============================================================

    @Test
    @DisplayName("公开详情：草稿博客 404")
    void getDraftIs404() {
        BlogEntity existing = blog(AUTHOR_ID, "t", "draft");
        when(blogMapper.selectById(1L)).thenReturn(existing);

        assertThatThrownBy(() -> blogService.getPublishedBlog(1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("博客不存在");
    }

    @Test
    @DisplayName("公开详情：published + 浏览数 +1（通过 update 走 view_count 自增）")
    void getPublishedIncrementsView() {
        BlogEntity existing = blog(AUTHOR_ID, "t", "published");
        existing.setViewCount(7);
        when(blogMapper.selectById(1L)).thenReturn(existing);
        when(blogMapper.update(eq(null), any(UpdateWrapper.class))).thenReturn(1);
        UserEntity u = new UserEntity();
        u.setId(AUTHOR_ID);
        u.setUsername("alice");
        when(userMapper.selectById(AUTHOR_ID)).thenReturn(u);

        BlogDtos.BlogDetail detail = blogService.getPublishedBlog(1L);

        assertThat(detail.status()).isEqualTo("published");
        assertThat(detail.viewCount()).isEqualTo(8);
        assertThat(detail.authorName()).isEqualTo("alice");
        verify(blogMapper, times(1)).update(eq(null), any(UpdateWrapper.class));
    }

    // ============================================================
    //  评论
    // ============================================================

    @Test
    @DisplayName("添加评论：草稿博客被拒绝")
    void addCommentDraft() {
        BlogEntity existing = blog(AUTHOR_ID, "t", "draft");
        when(blogMapper.selectById(1L)).thenReturn(existing);

        BlogDtos.CreateCommentRequest req = new BlogDtos.CreateCommentRequest("内容");
        assertThatThrownBy(() -> blogService.addComment(OTHER_USER_ID, 1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已发布");
        verify(blogCommentMapper, never()).insert(any(BlogCommentEntity.class));
    }

    @Test
    @DisplayName("添加评论：published 博客任意登录用户可评论")
    void addCommentOk() {
        BlogEntity existing = blog(AUTHOR_ID, "t", "published");
        when(blogMapper.selectById(1L)).thenReturn(existing);
        when(blogCommentMapper.insert(any(BlogCommentEntity.class))).thenAnswer(inv -> {
            BlogCommentEntity c = inv.getArgument(0);
            c.setId(99L);
            return 1;
        });

        Long cid = blogService.addComment(OTHER_USER_ID, 1L,
                new BlogDtos.CreateCommentRequest("好看"));

        assertThat(cid).isEqualTo(99L);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<BlogCommentEntity> captor = ArgumentCaptor.forClass(BlogCommentEntity.class);
        verify(blogCommentMapper).insert(captor.capture());
        assertThat(captor.getValue().getAuthorId()).isEqualTo(OTHER_USER_ID);
        assertThat(captor.getValue().getBlogId()).isEqualTo(1L);
        assertThat(captor.getValue().getContent()).isEqualTo("好看");
    }

    @Test
    @DisplayName("删除评论：评论作者本人可删除")
    void deleteCommentByAuthor() {
        BlogCommentEntity c = comment(1L, OTHER_USER_ID);
        when(blogCommentMapper.selectById(10L)).thenReturn(c);

        blogService.deleteComment(OTHER_USER_ID, 10L);

        verify(blogCommentMapper).deleteById(10L);
    }

    @Test
    @DisplayName("删除评论：博客作者可删除自己博客下的任意评论")
    void deleteCommentByBlogAuthor() {
        BlogCommentEntity c = comment(1L, OTHER_USER_ID);
        BlogEntity blog = blog(AUTHOR_ID, "t", "published");
        when(blogCommentMapper.selectById(10L)).thenReturn(c);
        when(blogMapper.selectById(1L)).thenReturn(blog);

        blogService.deleteComment(AUTHOR_ID, 10L);

        verify(blogCommentMapper).deleteById(10L);
    }

    @Test
    @DisplayName("删除评论：无关用户被 403 拒绝")
    void deleteCommentForbidden() {
        BlogCommentEntity c = comment(1L, OTHER_USER_ID);
        BlogEntity blog = blog(AUTHOR_ID, "t", "published");
        Long stranger = 999L;
        when(blogCommentMapper.selectById(10L)).thenReturn(c);
        when(blogMapper.selectById(1L)).thenReturn(blog);

        assertThatThrownBy(() -> blogService.deleteComment(stranger, 10L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无权");
        verify(blogCommentMapper, never()).deleteById(anyLong());
    }

    @Test
    @DisplayName("删除评论：评论不存在 404")
    void deleteCommentNotFound() {
        when(blogCommentMapper.selectById(10L)).thenReturn(null);
        assertThatThrownBy(() -> blogService.deleteComment(AUTHOR_ID, 10L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("评论不存在");
    }

    // ============================================================
    //  列表查询（含分页）
    // ============================================================

    @Test
    @DisplayName("公开列表：pageSize 会被业务层约束（此处只验证返回结构）")
    void listPublishedReturnsPage() {
        BlogEntity b = blog(AUTHOR_ID, "t", "published");
        Page<BlogEntity> pageResult = new Page<>(1, 20);
        pageResult.setRecords(List.of(b));
        pageResult.setTotal(1);
        when(blogMapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class))).thenReturn(pageResult);
        when(userMapper.selectBatchIds(any())).thenReturn(List.of(userEntity(AUTHOR_ID, "alice")));

        BlogDtos.PageResult<BlogDtos.BlogListItem> result =
                blogService.listPublishedBlogs(1, 20, null, null, null);

        assertThat(result.items()).hasSize(1);
        assertThat(result.total()).isEqualTo(1L);
        assertThat(result.items().get(0).authorName()).isEqualTo("alice");
    }

    // ============================================================
    //  工具
    // ============================================================

    @Test
    @DisplayName("normalizeTags：空白字符串视为 null")
    void normalizeTags() {
        assertThat(BlogService.normalizeTags(null)).isNull();
        assertThat(BlogService.normalizeTags("")).isNull();
        assertThat(BlogService.normalizeTags("   ")).isNull();
        assertThat(BlogService.normalizeTags(" a, b ")).isEqualTo("a, b");
    }

    // ============================================================
    //  工厂方法
    // ============================================================

    private BlogEntity blog(Long authorId, String title, String status) {
        BlogEntity b = new BlogEntity();
        b.setId(1L);
        b.setAuthorId(authorId);
        b.setTitle(title);
        b.setSummary("s");
        b.setContentMd("c");
        b.setStatus(status);
        b.setViewCount(0);
        return b;
    }

    private BlogCommentEntity comment(Long blogId, Long authorId) {
        BlogCommentEntity c = new BlogCommentEntity();
        c.setId(10L);
        c.setBlogId(blogId);
        c.setAuthorId(authorId);
        c.setContent("text");
        return c;
    }

    private UserEntity userEntity(Long id, String name) {
        UserEntity u = new UserEntity();
        u.setId(id);
        u.setUsername(name);
        return u;
    }
}
