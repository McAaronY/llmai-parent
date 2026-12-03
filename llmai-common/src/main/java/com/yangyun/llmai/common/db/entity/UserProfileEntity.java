package com.yangyun.llmai.common.db.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;

/**
 * 用户资料扩展表 user_profiles（与 {@code users} 一对一）。
 *
 * <p>存放员工基本档案：姓名、联系方式、职位、薪资、招聘来源、简历等。
 *
 * <p><b>敏感字段</b>：{@code id_card}（身份证）、{@code bank_card}（银行卡）落库前由 {@code
 * com.yangyun.llmai.common.crypto.AesCipher} 加密，接口返回时脱敏。
 *
 * <p><b>简历</b>：Markdown 文本存 {@link #resumeMarkdown}；简历文件上传到对象存储后只存对象键 {@link #resumeFileKey} （对应
 * {@code file_records.object_key}）。
 *
 * <p><b>逻辑删除</b>：{@code deleted} 0=正常 1=已删除，查询一律带 {@code deleted = 0}。
 */
@Data
@TableName("user_profiles")
public class UserProfileEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  /** 归属用户ID（users.id，一对一） */
  private Long userId;

  /** 真实姓名 */
  private String realName;

  /** 手机号 */
  private String phone;

  /** 邮箱 */
  private String email;

  /** 身份证号（AES 密文） */
  private String idCard;

  /** 银行卡号（AES 密文） */
  private String bankCard;

  /** 开户行 */
  private String bankName;

  /** 职位 */
  private String position;

  /** 工资（税前，元/月） */
  private BigDecimal salary;

  /** 招聘来源：campus 校招 / social 社招 / referral 内推 / headhunter 猎头 / internal 内部转岗 / other 其他 */
  private String recruitSource;

  /** 入职日期 */
  private Date entryDate;

  /** 简历正文（Markdown 文本，无文件简历时使用） */
  private String resumeMarkdown;

  /** 简历文件对象键（存储内相对路径，对应 file_records.object_key） */
  private String resumeFileKey;

  /** 扩展字段1（预留，业务按需使用） */
  private String ext1;

  /** 扩展字段2（预留，业务按需使用） */
  private String ext2;

  /** 扩展字段3（预留，业务按需使用） */
  private String ext3;

  private Date createdAt;

  private Date updatedAt;

  /** 逻辑删除：0-正常，1-已删除 */
  private Integer deleted;
}
