package com.yangyun.llmai.file.blog;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.entity.BlogCommentEntity;
import com.yangyun.llmai.common.db.entity.BlogEntity;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.db.mapper.BlogCommentMapper;
import com.yangyun.llmai.common.db.mapper.BlogMapper;
import com.yangyun.llmai.common.db.mapper.UserMapper;
import com.yangyun.llmai.common.web.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 博客业务：
 * <ul>
 *   <li>用户可发布/编辑/删除自己的 Markdown 博客；</li>
 *   <li>其他登录用户可对博客发表评论；</li>
 *   <li>博客作者可删除自己博客下的任意评论，评论作者可删除自己的评论。</li>
 * </ul>
 *
 * <p>权限模型：操作者 ID（{@code currentUserId}）由 Controller 从 JWT 中解析后传入；
 * 所有"作者本人"判定在 Service 层进行，避免控制器重复编码。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BlogService {

    public static final String STATUS_DRAFT = "draft";
    public static final String STATUS_PUBLISHED = "published";

    /** 列表默认/最大单页条数（防止请求 ?pageSize=1000000 拖库）。 */
    public static final int MAX_PAGE_SIZE = 100;

    private final BlogMapper blogMapper;
    private final BlogCommentMapper blogCommentMapper;
    private final UserMapper userMapper;

    // ============================================================
    //  博客文章
    // ============================================================

    /**
     * 创建博客（默认草稿；publish=true 时直接置为已发布）。
     *
     * @return 新建博客 ID
     */
    @Transactional
    public Long createBlog(Long currentUserId, BlogDtos.CreateBlogRequest req) {
        requireLogin(currentUserId);
        Date now = new Date();
        BlogEntity blog = new BlogEntity();
        blog.setAuthorId(currentUserId);
        blog.setTitle(req.title().trim());
        blog.setSummary(req.summary());
        blog.setContentMd(req.contentMd());
        blog.setTags(normalizeTags(req.tags()));
        boolean publish = Boolean.TRUE.equals(req.publish());
        blog.setStatus(publish ? STATUS_PUBLISHED : STATUS_DRAFT);
        blog.setViewCount(0);
        blog.setCreatedAt(now);
        blog.setUpdatedAt(now);
        if (publish) {
            blog.setPublishedAt(now);
        }
        blogMapper.insert(blog);
        log.info("[Blog] 用户 {} 创建博客 id={} status={}", currentUserId, blog.getId(), blog.getStatus());
        return blog.getId();
    }

    /**
     * 编辑博客：仅作者本人可操作；未传字段保持原值。
     */
    @Transactional
    public void updateBlog(Long currentUserId, Long blogId, BlogDtos.UpdateBlogRequest req) {
        requireLogin(currentUserId);
        BlogEntity blog = mustGetBlog(blogId);
        ensureAuthor(blog, currentUserId);

        if (req.title() != null) {
            String t = req.title().trim();
            if (t.isEmpty()) {
                throw BusinessException.badRequest("title 不能为空");
            }
            blog.setTitle(t);
        }
        if (req.summary() != null) {
            blog.setSummary(req.summary());
        }
        if (req.contentMd() != null) {
            if (req.contentMd().isBlank()) {
                throw BusinessException.badRequest("contentMd 不能为空");
            }
            blog.setContentMd(req.contentMd());
        }
        if (req.tags() != null) {
            blog.setTags(normalizeTags(req.tags()));
        }
        if (req.published() != null) {
            boolean wantPublished = req.published();
            boolean alreadyPublished = STATUS_PUBLISHED.equals(blog.getStatus());
            if (wantPublished && !alreadyPublished) {
                blog.setStatus(STATUS_PUBLISHED);
                blog.setPublishedAt(new Date());
            } else if (!wantPublished && alreadyPublished) {
                blog.setStatus(STATUS_DRAFT);
            }
        }
        blog.setUpdatedAt(new Date());
        blogMapper.updateById(blog);
        log.info("[Blog] 用户 {} 编辑博客 id={}", currentUserId, blogId);
    }

    /**
     * 删除博客：仅作者本人可操作；级联删除评论（同一事务）。
     */
    @Transactional
    public void deleteBlog(Long currentUserId, Long blogId) {
        requireLogin(currentUserId);
        BlogEntity blog = mustGetBlog(blogId);
        ensureAuthor(blog, currentUserId);
        blogCommentMapper.delete(new LambdaQueryWrapper<BlogCommentEntity>()
                .eq(BlogCommentEntity::getBlogId, blogId));
        blogMapper.deleteById(blogId);
        log.info("[Blog] 用户 {} 删除博客 id={}（含评论）", currentUserId, blogId);
    }

    /**
     * 公开博客详情（要求已发布）+ 浏览数 +1。
     */
    @Transactional
    public BlogDtos.BlogDetail getPublishedBlog(Long blogId) {
        BlogEntity blog = mustGetBlog(blogId);
        if (!STATUS_PUBLISHED.equals(blog.getStatus())) {
            throw new BusinessException(404, "博客不存在");
        }
        // 浏览数 +1：使用 updateById 触发 updated_at 会带来副作用，故直接走 SQL
        blogMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<BlogEntity>()
                .eq("id", blogId)
                .setSql("view_count = view_count + 1"));
        blog.setViewCount(blog.getViewCount() == null ? 1 : blog.getViewCount() + 1);
        return toDetail(blog, lookupUsername(blog.getAuthorId()));
    }

    /**
     * 当前用户的全部博客（含草稿），按更新时间倒序。
     */
    public BlogDtos.PageResult<BlogDtos.BlogListItem> listMyBlogs(Long currentUserId, int page, int pageSize) {
        requireLogin(currentUserId);
        Page<BlogEntity> p = new Page<>(page, pageSize);
        IPage<BlogEntity> result = blogMapper.selectPage(p, new LambdaQueryWrapper<BlogEntity>()
                .eq(BlogEntity::getAuthorId, currentUserId)
                .orderByDesc(BlogEntity::getUpdatedAt));
        return toPage(result, currentUserId);
    }

    /**
     * 公开博客列表（仅 published）。
     *
     * @param tag     可选，命中 tags 列中包含该字符串的记录（最简 contains 匹配）
     * @param author  可选，按作者 ID 过滤
     */
    public BlogDtos.PageResult<BlogDtos.BlogListItem> listPublishedBlogs(
            int page, int pageSize, String tag, Long author, String q) {
        Page<BlogEntity> p = new Page<>(page, pageSize);
        LambdaQueryWrapper<BlogEntity> wrapper = new LambdaQueryWrapper<BlogEntity>()
                .eq(BlogEntity::getStatus, STATUS_PUBLISHED)
                .orderByDesc(BlogEntity::getPublishedAt);
        if (author != null) {
            wrapper.eq(BlogEntity::getAuthorId, author);
        }
        if (tag != null && !tag.isBlank()) {
            wrapper.like(BlogEntity::getTags, tag.trim());
        }
        if (q != null && !q.isBlank()) {
            String like = "%" + q.trim() + "%";
            wrapper.and(w -> w.like(BlogEntity::getTitle, like).or().like(BlogEntity::getSummary, like));
        }
        IPage<BlogEntity> result = blogMapper.selectPage(p, wrapper);
        
        List<Long> blogIds = result.getRecords().stream()
            .map(BlogEntity::getId)
            .collect(Collectors.toList());
      
        if (!blogIds.isEmpty()) {
            QueryWrapper<BlogCommentEntity> commentWrapper = new QueryWrapper<BlogCommentEntity>()
                    .select("blog_id", "COUNT(*) AS comment_count")
                    .in("blog_id", blogIds)
                    .groupBy("blog_id");
            List<Map<String, Object>> countList = blogCommentMapper.selectMaps(commentWrapper);
            countList.forEach(i->{
                result.getRecords().forEach(b->{
                  Long  blogId = ((Number) i.get("blog_id")).longValue();
                  if(b.getId()==blogId){
                         b.setCommentCount(((Number) i.get("comment_count")).intValue());
                  }
                });
            });
        }
        return toPage(result, null);
    }

    // ============================================================
    //  评论
    // ============================================================

    /**
     * 添加评论：要求博客已发布；登录用户即可。
     */
    @Transactional
    public Long addComment(Long currentUserId, Long blogId, BlogDtos.CreateCommentRequest req) {
        requireLogin(currentUserId);
        BlogEntity blog = mustGetBlog(blogId);
        if (!STATUS_PUBLISHED.equals(blog.getStatus())) {
            throw new BusinessException(400, "仅可对已发布的博客发表评论");
        }
        BlogCommentEntity c = new BlogCommentEntity();
        c.setBlogId(blogId);
        c.setAuthorId(currentUserId);
        c.setContent(req.content().trim());
        c.setCreatedAt(new Date());
        blogCommentMapper.insert(c);
        log.info("[Blog] 用户 {} 对博客 {} 添加评论 id={}", currentUserId, blogId, c.getId());
        return c.getId();
    }

    /**
     * 博客的全部评论（按时间正序）。
     */
    public List<BlogDtos.CommentItem> listComments(Long blogId) {
        // 即便博客未发布，也允许作者本人查看自己博客的评论（保持接口对称），
        // Controller 可以叠加"仅作者可看未发布博客评论"的策略，但此处不做强制。
        List<BlogCommentEntity> rows = blogCommentMapper.selectList(
                new LambdaQueryWrapper<BlogCommentEntity>()
                        .eq(BlogCommentEntity::getBlogId, blogId)
                        .orderByAsc(BlogCommentEntity::getCreatedAt));
        if (rows.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Long, String> nameMap = lookupUsernames(
                rows.stream().map(BlogCommentEntity::getAuthorId).collect(Collectors.toSet()));
        return rows.stream()
                .map(c -> new BlogDtos.CommentItem(
                        c.getId(),
                        c.getBlogId(),
                        c.getAuthorId(),
                        nameMap.getOrDefault(c.getAuthorId(), "未知用户"),
                        c.getContent(),
                        c.getCreatedAt()))
                .toList();
    }

    /**
     * 删除评论：作者本人可删除自己评论；博客作者可删除自己博客下任意评论。
     */
    @Transactional
    public void deleteComment(Long currentUserId, Long commentId) {
        requireLogin(currentUserId);
        BlogCommentEntity c = blogCommentMapper.selectById(commentId);
        if (c == null) {
            throw new BusinessException(404, "评论不存在");
        }
        boolean isCommentAuthor = c.getAuthorId().equals(currentUserId);
        if (!isCommentAuthor) {
            BlogEntity blog = mustGetBlog(c.getBlogId());
            if (!blog.getAuthorId().equals(currentUserId)) {
                throw new BusinessException(403, "无权删除该评论");
            }
        }
        blogCommentMapper.deleteById(commentId);
        log.info("[Blog] 用户 {} 删除评论 id={}", currentUserId, commentId);
    }

    // ============================================================
    //  私有辅助
    // ============================================================

    private BlogEntity mustGetBlog(Long blogId) {
        BlogEntity blog = blogMapper.selectById(blogId);
        if (blog == null) {
            throw new BusinessException(404, "博客不存在");
        }
        return blog;
    }

    private void ensureAuthor(BlogEntity blog, Long currentUserId) {
        if (!blog.getAuthorId().equals(currentUserId)) {
            throw new BusinessException(403, "仅作者本人可操作该博客");
        }
    }

    private void requireLogin(Long currentUserId) {
        if (currentUserId == null) {
            throw new BusinessException(401, "请先登录");
        }
    }

    private String lookupUsername(Long userId) {
        if (userId == null) {
            return "未知用户";
        }
        UserEntity u = userMapper.selectById(userId);
        return u == null ? "未知用户" : (u.getUsername() == null ? "未知用户" : u.getUsername());
    }

    private Map<Long, String> lookupUsernames(Set<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyMap();
        }
        List<UserEntity> users = userMapper.selectByIds(ids);
        Map<Long, String> map = new HashMap<>();
        for (UserEntity u : users) {
            map.put(u.getId(), u.getUsername() == null ? "未知用户" : u.getUsername());
        }
        return map;
    }

    private BlogDtos.PageResult<BlogDtos.BlogListItem> toPage(IPage<BlogEntity> p, Long authorFilterHint) {
        List<BlogEntity> records = p.getRecords();
        if (records.isEmpty()) {
            return new BlogDtos.PageResult<>(Collections.emptyList(), p.getTotal(), (int) p.getCurrent(), (int) p.getSize());
        }
        Set<Long> authorIds = records.stream().map(BlogEntity::getAuthorId).collect(Collectors.toSet());
        Map<Long, String> nameMap = lookupUsernames(authorIds);
        List<BlogDtos.BlogListItem> items = records.stream()
                .map(b -> new BlogDtos.BlogListItem(
                        b.getId(),
                        b.getAuthorId(),
                        nameMap.getOrDefault(b.getAuthorId(), "未知用户"),
                        b.getTitle(),
                        b.getSummary(),
                        b.getStatus(),
                        b.getViewCount(),
                        b.getCommentCount(),
                        b.getTags(),
                        b.getCreatedAt(),
                        b.getUpdatedAt(),
                        b.getPublishedAt()))
                .toList();
        return new BlogDtos.PageResult<>(items, p.getTotal(), (int) p.getCurrent(), (int) p.getSize());
    }

    private BlogDtos.BlogDetail toDetail(BlogEntity b, String authorName) {
        return new BlogDtos.BlogDetail(
                b.getId(),
                b.getAuthorId(),
                authorName,
                b.getTitle(),
                b.getSummary(),
                b.getContentMd(),
                b.getStatus(),
                b.getViewCount(),
                b.getTags(),
                b.getCreatedAt(),
                b.getUpdatedAt(),
                b.getPublishedAt());
    }

    /** 简单 trim 标签字符串；不去重/不规范化（最简实现）。 */
    static String normalizeTags(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
