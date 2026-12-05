package com.yangyun.llmai.rbac.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yangyun.llmai.rbac.entity.DepartmentEntity;
import org.apache.ibatis.annotations.Mapper;

/** 部门表 Mapper（查询条件由 LambdaQueryWrapper 构造，无自定义 SQL）。 */
@Mapper
public interface DepartmentMapper extends BaseMapper<DepartmentEntity> {}
