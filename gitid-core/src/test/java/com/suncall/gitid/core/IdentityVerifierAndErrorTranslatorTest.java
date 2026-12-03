package com.suncall.gitid.core;

import com.suncall.gitid.core.git.GitCliAdapter;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.verify.ErrorTranslator;
import com.suncall.gitid.core.verify.IdentityVerifier;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdentityVerifierAndErrorTranslatorTest {

    @Test
    void parsesSshUsernamesAcrossSupportedPlatforms() {
        assertEquals("jonni-dev", IdentityVerifier.parseSshUsername(
                "Hi jonni-dev! You've successfully authenticated, but GitHub does not provide shell access.").orElseThrow());
        assertEquals("jonni_gitee", IdentityVerifier.parseSshUsername(
                "Hi @jonni_gitee(jonni)! You've successfully authenticated, but GITEE.COM does not provide shell access.").orElseThrow());
        assertEquals("jonniyang", IdentityVerifier.parseSshUsername(
                "Hi 阳仔(@jonniyang)! You've successfully authenticated, but GITEE.COM does not provide shell access.").orElseThrow());
        assertEquals("jonniyang", IdentityVerifier.parseSshUsername(
                "Hi \u001B[36;01mJonniYang(@jonniyang)\u001B[0m! You've \u001B[32msuccessfully\u001B[0m authenticated, but GITEE.COM does not provide shell access.").orElseThrow());
        assertEquals("jonni_gitee", IdentityVerifier.parseSshUsername(
                "Hi Jonni Yang(@jonni_gitee)! You've successfully authenticated, but GITEE.COM does not provide shell access.").orElseThrow());
        assertEquals("yang.dev", IdentityVerifier.parseSshUsername(
                "Welcome to GitLab, @yang.dev!").orElseThrow());
        assertEquals("jonni_gitcode", IdentityVerifier.parseSshUsername(
                "Welcome to GitCode, @jonni_gitcode!").orElseThrow());
        assertEquals("jonni_gitcode", IdentityVerifier.parseSshUsername(
                "Welcome to AtomGit, @jonni_gitcode!").orElseThrow());
        assertEquals("J_onni", IdentityVerifier.parseSshUsername(
                """
                ** WARNING: connection is not using a post-quantum key exchange algorithm.
                ** This session may be vulnerable to "store now, decrypt later" attacks.
                ** The server may need to be upgraded. See https://openssh.com/pq.html
                remote: Welcome to GitCode, J_onni
                """).orElseThrow());
    }

    @Test
    void detectsDualVerificationMatchAndCrossAccountMismatch() throws Exception {
        IdentityVerifier verifier = new IdentityVerifier();
        AccountRecord expected = new AccountRecord(
                "acc-1", PlatformType.GITHUB, "公司号", "yang-corp", "yang@corp.com",
                AuthType.SSH, "account:1", "gitid-github-1", "", true, "now");

        IdentityVerifier.VerificationResult ok = verifier.verifyAccount(
                expected,
                acc -> new GitCliAdapter.CommandResult(1, "", "Hi yang-corp! You've successfully authenticated, but GitHub does not provide shell access."),
                acc -> Optional.of("yang-corp"));
        assertTrue(ok.matched());

        IdentityVerifier.VerificationResult mismatch = verifier.verifyAccount(
                expected,
                acc -> new GitCliAdapter.CommandResult(1, "", "Hi jonni-dev! You've successfully authenticated, but GitHub does not provide shell access."),
                acc -> Optional.of("yang-corp"));
        assertFalse(mismatch.matched());
        assertTrue(mismatch.summary().contains("身份不一致"));
        assertEquals("IDENTITY_MISMATCH", mismatch.hint().code());

        // Leading '@' in saved account username should normalize cleanly
        AccountRecord prefixed = new AccountRecord(
                "acc-2", PlatformType.GITEE, "Gitee", "@jonniyang", "j@suncall.net",
                AuthType.SSH, "account:2", "gitid-gitee-2", "", true, "now");
        IdentityVerifier.VerificationResult giteeOk = verifier.verifyAccount(
                prefixed,
                acc -> new GitCliAdapter.CommandResult(1, "", "Hi 阳仔(@jonniyang)! You've successfully authenticated, but GITEE.COM does not provide shell access."),
                acc -> Optional.of("jonniyang"));
        assertTrue(giteeOk.matched());
        assertEquals("jonniyang", giteeOk.sshUsername());

        // SSH ok + PAT API error should clearly report TOKEN_VERIFY_FAILED
        IdentityVerifier.VerificationResult tokenErr = verifier.verifyAccount(
                prefixed,
                acc -> new GitCliAdapter.CommandResult(1, "", "Hi 阳仔(@jonniyang)! You've successfully authenticated, but GITEE.COM does not provide shell access."),
                acc -> {
                    throw new IOException("HTTP 401 Unauthorized");
                });
        assertFalse(tokenErr.matched());
        assertEquals("jonniyang", tokenErr.sshUsername());
        assertEquals("TOKEN_VERIFY_FAILED", tokenErr.hint().code());

        // HTTPS_PAT account skips SSH probe and verifies PAT directly
        AccountRecord httpsAcc = new AccountRecord(
                "acc-3", PlatformType.GITHUB, "HTTPS 账号", "@yang-corp", "yang@corp.com",
                AuthType.HTTPS_PAT, "account:3", "gitid-github-3", "", true, "now");
        IdentityVerifier.VerificationResult httpsOk = verifier.verifyAccount(
                httpsAcc,
                acc -> {
                    throw new AssertionError("HTTPS_PAT should not invoke sshProbe");
                },
                acc -> Optional.of("yang-corp"));
        assertTrue(httpsOk.matched());
        assertEquals("yang-corp", httpsOk.apiUsername());

        // GitCode SSH welcome banner without exclamation mark and with OpenSSH post-quantum warning passes dual verification
        AccountRecord gitcodeAcc = new AccountRecord(
                "acc-4", PlatformType.GITCODE, "Jonni-GitCode", "J_onni", "dev@suncall.com",
                AuthType.SSH, "account:4", "gitid-gitcode-4", "", true, "now");
        IdentityVerifier.VerificationResult gitcodeOk = verifier.verifyAccount(
                gitcodeAcc,
                acc -> new GitCliAdapter.CommandResult(0, "", """
                        ** WARNING: connection is not using a post-quantum key exchange algorithm.
                        ** This session may be vulnerable to "store now, decrypt later" attacks.
                        ** The server may need to be upgraded. See https://openssh.com/pq.html
                        remote: Welcome to GitCode, J_onni
                        """),
                acc -> Optional.of("J_onni"));
        assertTrue(gitcodeOk.matched());
        assertEquals("J_onni", gitcodeOk.sshUsername());
    }

    @Test
    void translatesCrypticGitErrorsToBilingualGuidanceWithoutInformalJargon() {
        var pubkey = ErrorTranslator.translate("git@github.com: Permission denied (publickey).");
        assertEquals("SSH_PUBLICKEY_DENIED", pubkey.code());
        assertBilingualAndClean(pubkey, "Permission denied (publickey)");

        var https403 = ErrorTranslator.translate("remote: Permission to corp/repo.git denied to personal-user. fatal: unable to access '...': The requested URL returned error: 403");
        assertEquals("HTTPS_CREDENTIAL_MISMATCH", https403.code());
        assertBilingualAndClean(https403, "403");

        var diverged = ErrorTranslator.translate("! [rejected] main -> main (non-fast-forward)");
        assertEquals("REMOTE_DIVERGED", diverged.code());
        assertBilingualAndClean(diverged, "non-fast-forward");

        var fetchFirst = ErrorTranslator.translate("! [rejected] main -> main (fetch first)");
        assertEquals("REMOTE_DIVERGED", fetchFirst.code());
        assertBilingualAndClean(fetchFirst, "fetch first");

        var unrelated = ErrorTranslator.translate("From gitid-gitee-f9cb949a:jonniyang/SunCall\n + 6ba5e70...9f94561 main -> origin/main (forced update)\nfatal: refusing to merge unrelated histories");
        assertEquals("UNRELATED_HISTORIES", unrelated.code());
        assertBilingualAndClean(unrelated, "refusing to merge unrelated histories");

        var forcedUpdate = ErrorTranslator.translate(" + 6ba5e70...9f94561 main -> origin/main (forced update)");
        assertEquals("REMOTE_FORCED_UPDATE", forcedUpdate.code());
        assertBilingualAndClean(forcedUpdate, "(forced update)");

        var hashUnsupported = ErrorTranslator.translate("fatal: the receiving end does not support this repository's hash algorithm");
        assertEquals("HASH_ALGORITHM_UNSUPPORTED", hashUnsupported.code());
        assertBilingualAndClean(hashUnsupported, "hash algorithm");
        assertTrue(hashUnsupported.plainExplanation().contains("SHA-256"));
        assertTrue(hashUnsupported.plainExplanation().contains("SHA-1"));
        assertTrue(hashUnsupported.plainExplanation().contains("Gitee"));

        var imageRepo = ErrorTranslator.translate("fatal: <CH.00905401> This operation is not allowed because the repository is an image repository.");
        assertEquals("REMOTE_IMAGE_REPOSITORY_READONLY", imageRepo.code());
        assertBilingualAndClean(imageRepo, "image repository");

        var patScope = ErrorTranslator.translate(
                "HTTP 403 调用失败 (GitHub): {\"message\":\"Resource not accessible by personal access token\","
                        + "\"documentation_url\":\"https://docs.github.com/rest/actions/workflows#create-a-workflow-dispatch-event\",\"status\":\"403\"}");
        assertEquals("PAT_SCOPE_INSUFFICIENT", patScope.code());
        assertBilingualAndClean(patScope, "Resource not accessible by personal access token");
        assertTrue(patScope.suggestedAction().contains("Actions"));
        assertTrue(patScope.suggestedAction().contains("workflow"));

        var ansiStripped = ErrorTranslator.translate("\u001B[31mSome raw error\u001B[0m");
        assertFalse(ansiStripped.plainExplanation().contains("\u001B"));
        assertFalse(ansiStripped.plainExplanation().contains("[31m"));
    }

    private static void assertBilingualAndClean(ErrorTranslator.TranslatedError err, String expectedEnglish) {
        assertTrue(err.title().contains(expectedEnglish), "Title should keep English text: " + err.title());
        assertTrue(err.title().contains("（") && err.title().contains("）"), "Title should include Chinese explanation in parentheses: " + err.title());
        assertFalse(err.title().contains("大白话"));
        assertFalse(err.plainExplanation().contains("大白话"));
        assertFalse(err.suggestedAction().contains("大白话"));
    }
}
