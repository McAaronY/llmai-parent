package com.yangyun.llmai.oa.dto;

import lombok.Data;

/** 公告数据传输对象。 */
public class AnnouncementDtos {

    @Data
    public static class CreateAnnouncementRequest {
        private String title;
        private String content;
        private String type; // normal, important, urgent
        private Long publisherId;
        private Integer isTop; // 0 or 1
        private java.util.Date startTime;
        private java.util.Date endTime;
    }

    @Data
    public static class UpdateAnnouncementRequest {
        private String title;
        private String content;
        private String type;
        private Integer isTop;
        private java.util.Date startTime;
        private java.util.Date endTime;
    }

    @Data
    public static class AnnouncementResponse {
        private Long id;
        private String title;
        private String content;
        private String type;
        private Long publisherId;
        private Integer isTop;
        private java.util.Date startTime;
        private java.util.Date endTime;
        private Integer viewCount;
        private java.util.Date createdAt;
        private java.util.Date updatedAt;
    }

    @Data
    public static class PageResult<T> {
        private java.util.List<T> records;
        private long total;
        private long current;
        private long size;
        private long pages;

        public java.util.List<T> getRecords() {
            return records;
        }

        public long getTotal() {
            return total;
        }

        public long getCurrent() {
            return current;
        }

        public long getSize() {
            return size;
        }

        public long getPages() {
            return pages;
        }
    }
}
