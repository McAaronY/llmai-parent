package com.yangyun.llmai.common.db.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yangyun.llmai.common.db.entity.TUserEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface TUserMapper extends BaseMapper<TUserEntity> {

    /**
     * 启动时恢复活跃 Bot：只有至少有一条 t_users 记录且 active=1 的 bot 才会被初始化
     * （迁移规格 5.7 第 5 步，保持原 JOIN 语义）。
     */
    @Select("""
            SELECT DISTINCT t.token FROM t_users t
            INNER JOIN bots b ON t.token = b.token
            WHERE b.active = 1
            """)
    List<String> selectActiveBotTokens();
}
