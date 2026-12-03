package com.suncall.gitid.core;

import com.suncall.gitid.core.account.AccountService;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.AuthType;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.security.InMemoryCredentialVault;
import com.suncall.gitid.core.storage.DatabaseManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountServiceTest {

    @Test
    void crudStoresMetadataInSqliteAndTokenOnlyInVault(@TempDir Path tempDir) throws Exception {
        DatabaseManager db = new DatabaseManager(tempDir.resolve("gitid.db"));
        db.migrate();
        InMemoryCredentialVault vault = new InMemoryCredentialVault();
        AccountService service = new AccountService(db, vault);

        char[] rawPat = "ghp_secretTokenForCorp123456".toCharArray();
        AccountRecord corp = service.createAccount(
                PlatformType.GITHUB, "公司账号", "yang-corp", "yang@corp.com",
                AuthType.SSH, "/tmp/keys/id_corp.pub", rawPat);

        assertTrue(corp.sshHostAlias().startsWith("gitid-github-"));
        assertTrue(service.hasToken(corp.id()));
        assertArrayEquals("ghp_secretTokenForCorp123456".toCharArray(), service.loadToken(corp.id()).orElseThrow());

        // Verify SQLite never contains the plaintext PAT
        try (Connection conn = db.openConnection();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT credential_ref, label FROM accounts WHERE id='" + corp.id() + "'")) {
            assertTrue(rs.next());
            assertEquals("account:" + corp.id(), rs.getString("credential_ref"));
        }

        AccountRecord gitee = service.createAccount(
                PlatformType.GITEE, "Gitee 镜像", "jonni_gitee", "jonni@suncall.com",
                AuthType.SSH, "/tmp/keys/id_gitee.pub", null);
        assertEquals(1, service.listByPlatform(PlatformType.GITEE).size());
        assertEquals(2, service.listAll().size());

        AccountRecord updated = service.updateAccount(
                corp.id(), "公司主号", "yang-corp2", "yang2@corp.com",
                AuthType.SSH, "/tmp/keys/id_corp2.pub", false);
        assertFalse(updated.enabled());
        assertEquals("yang2@corp.com", updated.email());

        service.deleteAccount(corp.id());
        assertTrue(service.findById(corp.id()).isEmpty());
        assertTrue(vault.get(corp.credentialRef()).isEmpty());
        List<AccountRecord> left = service.listAll();
        assertEquals(1, left.size());
        assertEquals(gitee.id(), left.get(0).id());
    }
}
