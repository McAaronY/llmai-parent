package com.yangyun.llmai.common.db.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 平台登录用户表 users。 */
@Data
@TableName("users")
public class UserEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  private String username;

  /** bcrypt 哈希 */
  private String password;

  /** 'user' | 'admin' */
  private String role;

  /**
   * 账号状态：enabled / disabled。
   *
   * <p>放在 users 表而非 user_profiles，是为了让登录校验与鉴权回查这条热路径无需多表 join； 禁用后由管理接口发布 {@code
   * UserStatusChangedEvent} 清除该用户全部登录会话，令其立即下线。
   */
  private String status;

  /** 密码版本号：每次修改密码自增，用于让旧 JWT 失效。 签发 token 时把当前值写入 claims， 校验时与 DB 实时值比对，不一致 → 401。 */
  private Integer passwordVersion;
}
