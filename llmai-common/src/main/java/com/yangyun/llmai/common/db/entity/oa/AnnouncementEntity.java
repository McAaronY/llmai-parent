package com.yangyun.llmai.common.db.entity.oa;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/** 办公自动化 - 公告通知表 oa_announcements。 */
@Data
@TableName("oa_announcements")
public class AnnouncementEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 公告标题。 */
    private String title;

    /** 公告内容（支持HTML或Markdown）。 */
    private String content;

    /** 公告类型：normal(普通)、important(重要)、urgent(紧急)。 */
    private String type;

    /** 发布者ID（关联 users.id）。 */
    private Long publisherId;

    /** 是否置顶：0-否，1-是。 */
    private Integer isTop;

    /** 开始生效时间。 */
    private Date startTime;

    /** 结束失效时间。 */
    private Date endTime;

    /** 查看次数。 */
    private Integer viewCount;

    private Date createdAt;

    private Date updatedAt;
}