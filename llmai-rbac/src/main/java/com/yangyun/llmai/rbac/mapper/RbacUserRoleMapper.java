package com.yangyun.llmai.rbac.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yangyun.llmai.rbac.entity.RbacUserRoleEntity;
import org.apache.ibatis.annotations.Mapper;

/** 用户-角色关联表 Mapper。 */
@Mapper
public interface RbacUserRoleMapper extends BaseMapper<RbacUserRoleEntity> {}
