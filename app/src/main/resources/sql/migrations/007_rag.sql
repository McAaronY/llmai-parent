-- ============================================================
-- 007: 向量 RAG 知识库（Qdrant 外部索引 + MySQL 元数据）
-- 执行方式：手工在目标库执行一次（迁移脚本规范：只增不改，已执行后禁止修改）
-- 回滚方案：
--   DROP TABLE IF EXISTS rag_documents;
--   DROP TABLE IF EXISTS rag_knowledge_bases;
--   （Qdrant 侧的 collection 由 /api/admin/rag/knowledge-bases/{code} DELETE 负责删除）
-- ============================================================

CREATE TABLE IF NOT EXISTS rag_knowledge_bases (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    code            VARCHAR(64) NOT NULL COMMENT '业务唯一编码（Agent 的 rag-metadata.knowledge-bases 写它）',
    name            VARCHAR(128) NOT NULL COMMENT '展示名',
    description     VARCHAR(500) NOT NULL DEFAULT '' COMMENT '知识库说明',
    collection      VARCHAR(128) NOT NULL COMMENT 'Qdrant 集合名（服务端按前缀+code 生成）',
    embedding_model VARCHAR(128) NOT NULL COMMENT '创建时的 embedding 模型名（审计用）',
    vector_size     INT NOT NULL COMMENT '向量维度（与 embedding 模型一致，创建后不可改）',
    status          VARCHAR(16) NOT NULL DEFAULT 'active' COMMENT '状态：active/disabled',
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted         TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0正常 1已删除',
    UNIQUE KEY uk_rag_knowledge_bases_code (code),
    UNIQUE KEY uk_rag_knowledge_bases_collection (collection),
    INDEX idx_rag_knowledge_bases_status (status, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='向量知识库表（一个知识库对应一个 Qdrant 集合）';

CREATE TABLE IF NOT EXISTS rag_documents (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    kb_id        BIGINT NOT NULL COMMENT '归属知识库ID（rag_knowledge_bases.id）',
    kb_code      VARCHAR(64) NOT NULL COMMENT '知识库编码快照（检索链路按它定位集合）',
    title        VARCHAR(255) NOT NULL COMMENT '文档标题（回喂大模型时作为出处）',
    source_type  VARCHAR(32) NOT NULL DEFAULT 'text' COMMENT '来源类型：text/file/url',
    source_key   VARCHAR(500) NOT NULL DEFAULT '' COMMENT '来源标识（文件对象键 / URL）',
    chunk_count  INT NOT NULL DEFAULT 0 COMMENT '切片数量',
    char_count   INT NOT NULL DEFAULT 0 COMMENT '正文字符数',
    status       VARCHAR(16) NOT NULL DEFAULT 'active' COMMENT '状态：active/deleted',
    created_by   BIGINT NOT NULL DEFAULT 0 COMMENT '入库人用户ID（系统任务为 0）',
    created_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted      TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0正常 1已删除',
    INDEX idx_rag_documents_kb (kb_id, deleted, id),
    INDEX idx_rag_documents_kb_code (kb_code, deleted),
    CONSTRAINT fk_rag_documents_kb FOREIGN KEY (kb_id) REFERENCES rag_knowledge_bases (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库文档表（正文与向量存 Qdrant，本表存元数据）';