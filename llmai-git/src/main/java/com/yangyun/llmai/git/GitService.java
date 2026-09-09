package com.yangyun.llmai.git;

import com.yangyun.llmai.common.config.AppProperties;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Git 仓库服务（对应 Go go-git v5：clone/pull/commit/push，Java 用 JGit 等价实现）。
 * 写操作有显式互斥锁（迁移规格 15.12 要求保留）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GitService {

    private final AppProperties props;
    private final ReentrantLock lock = new ReentrantLock();

    private Path repoDir() {
        return Paths.get("").toAbsolutePath().resolve(props.getRepoName());
    }

    private String remoteUrl() {
        return "https://github.com/" + props.getGithubOwner() + "/" + props.getRepoName() + ".git";
    }

    private UsernamePasswordCredentialsProvider credentials() {
        // GitHub PAT over HTTPS
        return new UsernamePasswordCredentialsProvider("x-access-token", props.getGithubToken());
    }

    /** 确保本地已克隆（不存在则 clone）。 */
    public void ensureCloned() throws Exception {
        if (!props.gitReady()) {
            throw new IllegalStateException("GitHub 配置不完整（REPO_NAME/GITHUB_OWNER/GITHUB_TOKEN）");
        }
        Path dir = repoDir();
        if (Files.exists(dir.resolve(".git"))) {
            return;
        }
        log.info("克隆仓库 {} → {}", remoteUrl(), dir);
        try (Git ignored = Git.cloneRepository()
                .setURI(remoteUrl())
                .setDirectory(dir.toFile())
                .setCredentialsProvider(credentials())
                .call()) {
            // try-with-resources 仅保证释放
        }
    }

    /** POST /api/repo/save：add . → commit → push（失败回滚由文件系统状态天然保持）。 */
    public String save(String message) throws Exception {
        lock.lock();
        try {
            ensureCloned();
            try (Git git = Git.open(repoDir().toFile())) {
                git.add().addFilepattern(".").call();
                var status = git.status().call();
                boolean hasChanges = !status.isClean();
                if (!hasChanges) {
                    return "无变更需要提交";
                }
                git.commit()
                        .setMessage(message == null || message.isBlank() ? "auto save" : message)
                        .setAuthor("serverhub", "serverhub@localhost")
                        .setAllowEmpty(false)
                        .call();
                git.push().setCredentialsProvider(credentials()).call();
                return "已提交并推送: " + (message == null ? "auto save" : message);
            }
        } finally {
            lock.unlock();
        }
    }

    /** GET /api/repo/refresh：fetch + reset --hard origin/&lt;branch&gt; 强制刷新。 */
    public String refresh() throws Exception {
        lock.lock();
        try {
            ensureCloned();
            try (Git git = Git.open(repoDir().toFile())) {
                String branch = git.getRepository().getBranch();
                git.fetch().setCredentialsProvider(credentials()).setRemote("origin").call();
                git.reset()
                        .setMode(org.eclipse.jgit.api.ResetCommand.ResetType.HARD)
                        .setRef("origin/" + branch)
                        .call();
                return "已强制刷新至 origin/" + branch;
            }
        } finally {
            lock.unlock();
        }
    }

    @PreDestroy
    public void close() {
        // JGit 每次操作即开即关，无需长连接清理
    }
}
