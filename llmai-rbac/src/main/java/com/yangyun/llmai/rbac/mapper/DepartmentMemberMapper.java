package com.yangyun.llmai.rbac.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yangyun.llmai.rbac.entity.DepartmentMemberEntity;
import org.apache.ibatis.annotations.Mapper;

/** 部门成员表 Mapper（查询条件由 LambdaQueryWrapper 构造，无自定义 SQL）。 */
@Mapper
public interface DepartmentMemberMapper extends BaseMapper<DepartmentMemberEntity> {}
