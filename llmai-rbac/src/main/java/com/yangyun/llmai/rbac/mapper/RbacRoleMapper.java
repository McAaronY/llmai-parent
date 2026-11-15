package com.yangyun.llmai.rbac.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yangyun.llmai.rbac.entity.RbacRoleEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 角色表 Mapper。 */
@Mapper
public interface RbacRoleMapper extends BaseMapper<RbacRoleEntity> {

    /** 查询用户拥有的全部角色编码（由 rbac_user_role + rbac_role 关联）。 */
    @Select("SELECT r.code FROM rbac_role r "
            + "INNER JOIN rbac_user_role ur ON ur.role_id = r.id "
            + "WHERE ur.user_id = #{userId} AND r.code IS NOT NULL AND r.code <> ''")
    List<String> selectRoleCodesByUserId(@Param("userId") Long userId);
}