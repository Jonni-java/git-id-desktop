package com.suncall.gitid.core.git;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.StoredConfig;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevSort;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Read-only local Git repository inspector backed by JGit (never performs network/auth operations).
 */
public final class LocalRepoInspector {

    public record RepoStatus(
            String rootPath,
            String currentBranch,
            String localUserName,
            String localUserEmail,
            Map<String, String> remotes,
            String fingerprint,
            boolean hasCommits
    ) {
    }

    public RepoStatus inspect(Path anyPathInsideRepo) throws IOException {
        Path start = anyPathInsideRepo.toAbsolutePath().normalize();
        FileRepositoryBuilder builder = new FileRepositoryBuilder()
                .findGitDir(start.toFile());
        if (builder.getGitDir() == null) {
            throw new IOException("未找到 .git 仓库目录: " + start);
        }
        try (Repository repo = builder.build()) {
            Path workTree = repo.getWorkTree().toPath().toAbsolutePath().normalize();
            String branch = Optional.ofNullable(repo.getBranch()).orElse("main");

            StoredConfig cfg = repo.getConfig();
            String userName = Optional.ofNullable(cfg.getString("user", null, "name")).orElse("");
            String userEmail = Optional.ofNullable(cfg.getString("user", null, "email")).orElse("");

            Map<String, String> remotes = new LinkedHashMap<>();
            for (String name : cfg.getSubsections("remote")) {
                String url = cfg.getString("remote", name, "url");
                if (url != null) {
                    remotes.put(name, url);
                }
            }

            String rootCommit = findEarliestCommitId(repo);
            boolean hasCommits = rootCommit != null;
            String fingerprint = hasCommits
                    ? "git-root:" + rootCommit
                    : "repo-hash:" + sha256(remotes.getOrDefault("origin", workTree.toString()) + "|" + workTree);

            return new RepoStatus(workTree.toString(), branch, userName, userEmail, remotes, fingerprint, hasCommits);
        }
    }

    public boolean isGitRepository(Path path) {
        if (path == null || !Files.exists(path)) {
            return false;
        }
        FileRepositoryBuilder builder = new FileRepositoryBuilder()
                .findGitDir(path.toAbsolutePath().normalize().toFile());
        return builder.getGitDir() != null;
    }

    private static String findEarliestCommitId(Repository repo) {
        try {
            ObjectId head = repo.resolve("HEAD");
            if (head == null) {
                return null;
            }
            try (Git git = new Git(repo);
                 RevWalk walk = new RevWalk(repo)) {
                RevCommit tip = walk.parseCommit(head);
                walk.sort(RevSort.REVERSE);
                walk.markStart(tip);
                RevCommit first = walk.next();
                return first != null ? first.getName() : head.getName();
            }
        } catch (IOException e) {
            return null;
        }
    }

    private static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
