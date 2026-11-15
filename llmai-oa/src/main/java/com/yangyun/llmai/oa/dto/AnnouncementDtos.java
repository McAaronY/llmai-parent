package com.yangyun.llmai.oa.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

import java.util.Date;

/** 公告数据传输对象。 */
public class AnnouncementDtos {

    /** 公告类型合法值：normal/important/urgent。 */
    private static final String TYPE_PATTERN = "normal|important|urgent";

    @Data
    public static class CreateAnnouncementRequest {
        @NotBlank(message = "公告标题不能为空")
        private String title;

        @NotBlank(message = "公告内容不能为空")
        private String content;

        @Pattern(regexp = TYPE_PATTERN, message = "公告类型不合法，仅支持 normal/important/urgent")
        private String type;

        @NotNull(message = "发布人ID不能为空")
        private Long publisherId;

        @Min(value = 0, message = "isTop 只能为 0 或 1")
        @Max(value = 1, message = "isTop 只能为 0 或 1")
        private Integer isTop;
        private Date startTime;
        private Date endTime;
    }

    @Data
    public static class UpdateAnnouncementRequest {
        private String title;
        private String content;

        @Pattern(regexp = TYPE_PATTERN, message = "公告类型不合法，仅支持 normal/important/urgent")
        private String type;

        @Min(value = 0, message = "isTop 只能为 0 或 1")
        @Max(value = 1, message = "isTop 只能为 0 或 1")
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
