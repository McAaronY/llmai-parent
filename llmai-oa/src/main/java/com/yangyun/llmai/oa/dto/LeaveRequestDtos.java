package com.yangyun.llmai.oa.dto;

import lombok.Data;

import java.util.Date;

/** 请假申请数据传输对象。 */
public class LeaveRequestDtos {

    @Data
    public static class CreateLeaveRequestRequest {
        private Long applicantId;
        private String leaveType; // sick, personal, vacation, other
        private Date startTime;
        private Date endTime;
        private Double days;
        private String reason;
    }

    @Data
    public static class UpdateLeaveRequestRequest {
        private String leaveType;
        private Date startTime;
        private Date endTime;
        private Double days;
        private String reason;
        private String status; // pending, approved, rejected, cancelled
        private String approvalComment;
    }

    @Data
    public static class LeaveRequestResponse {
        private Long id;
        private Long applicantId;
        private String leaveType;
        private Date startTime;
        private Date endTime;
        private Double days;
        private String reason;
        private String status;
        private Long approverId;
        private Date approveTime;
        private String approvalComment;
        private Date createdAt;
        private Date updatedAt;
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
