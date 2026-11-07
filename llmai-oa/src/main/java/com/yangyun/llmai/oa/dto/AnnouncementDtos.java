package com.yangyun.llmai.oa.dto;

import lombok.Data;

import java.util.Date;

/** 公告数据传输对象。 */
public class AnnouncementDtos {

    @Data
    public static class CreateAnnouncementRequest {
        private String title;
        private String content;
        private String type; // normal, important, urgent
        private Long publisherId;
        private Integer isTop; // 0 or 1
        private Date startTime;
        private Date endTime;
    }

    @Data
    public static class UpdateAnnouncementRequest {
        private String title;
        private String content;
        private String type;
        private Integer isTop;
        private Date startTime;
        private Date endTime;
    }

    @Data
    public static class AnnouncementResponse {
        private Long id;
        private String title;
        private String content;
        private String type;
        private Long publisherId;
        private Integer isTop;
        private Date startTime;
        private Date endTime;
        private Integer viewCount;
        private Date createdAt;
        private Date updatedAt;
    }
}
