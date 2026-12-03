[English](USER_GUIDE-en.md) | [Chinese (zh)](USER_GUIDE-zh.md)

# GitID Desktop User Guide (Beginner-Friendly & Multi-Platform PR Edition)

> **Who this is for**: Developers who simply switch branches, merge, commit, pull, and push inside IntelliJ IDEA, VS Code, or Terminal without wanting to memorize complex Git or SSH commands.  
> **In one sentence**: Configure which account owns which SSH key and project directory once, keep coding exactly as before, and let GitID isolate identities, block misdirected pushes, and centralize multi-platform distribution and PR inbox workflows.

---

## 1. Understand GitID Desktop in 30 Seconds

When working on both **work repositories** and **personal open-source repositories** (or holding accounts on GitHub, Gitee, GitCode, GitLab, and Gitea), three issues happen constantly:
1. Committing to a personal repository with a work email by mistake;
2. Mixing up SSH keys or cached HTTPS credentials across accounts, triggering `403` or `Permission denied` errors;
3. Pushing an open-source project to GitHub, Gitee, and GitCode separately while trying not to diverge history across mirrors when merging external PRs.

**How GitID Desktop solves this without changing your workflow**:
- Never alters your global `~/.gitconfig`; writes only repository-local `git config --local` entries for bound projects.
- Generates isolated `ed25519` keys and manages scoped `~/.ssh/config` host alias blocks (`IdentityAgent none` + `IdentitiesOnly yes`).
- Installs a Husky-compatible `pre-push` guard hook in each bound repository to stop wrong-account pushes before they leave your machine.
- Records an atomic snapshot before every config or hook edit so you can undo with one click at any time.

---

## 2. Installation & First Launch

### 2.1 macOS (Apple Silicon `mac-arm64` / Intel `mac-x64`)
1. Open `GitID-Desktop-1.0.0-mac-arm64.dmg` (or the matching architecture DMG) and drag **GitID Desktop.app** into **Applications**.
2. **If macOS warns that the app cannot be opened or is damaged**:  
   Because development snapshot builds are not yet notarized with an Apple Developer ID certificate, run the following command once in Terminal after moving the app into Applications:

```bash
xattr -cr "/Applications/GitID Desktop.app"
```

### 2.2 Windows & Linux
- **Windows 10 / 11 (64-bit)**: Run `GitID-Desktop-1.0.0-Win10-11-Setup.exe` and follow the installer; tokens are stored securely in Windows Credential Manager.
- **Linux (Ubuntu / Debian / RHEL / Fedora)**: Install the `.deb` or `.rpm` package; tokens are stored securely via Linux Secret Service (`libsecret`).

### 2.3 Navigation Overview
The left sidebar provides **7 core sections** (press `⌘K` on macOS or `Ctrl+K` on Windows/Linux anywhere for quick navigation):
- **Overview**: 3-step quick onboarding, 4 live KPI cards, and one-click action reminders.
- **Accounts & Keys**: Create isolated profiles across 5 platforms, generate/copy SSH public keys, write `known_hosts` fingerprints, and configure & test Personal Access Tokens (PATs).
- **Projects & Guard**: Bind existing folders, clone repositories with a chosen identity, and toggle/repair `pre-push` guards.
- **Multi-Platform & PR**: Contains **1-Primary-N-Targets Distribution** and the unified **PR / Issue Inbox**.
- **Snapshots & Undo**: Inspect config history and roll back any managed edit atomically.
- **User Guide**: Built-in beginner steps (with Simple / Detailed toggle), 5-platform PAT guide, plain-English error decoder, and rich bilingual offline manual viewer.
- **Settings**: 5 color themes (`suncall`, `mooncall`, `midnight-blue`, `mist-gray`, `clear-white`), follow-system appearance, reduced motion, remote update checks, and dual-mode uninstall.

---

## 3. Create Isolated Accounts, SSH Keys & Host Fingerprints

### 3.1 Add an Account
1. Go to **Accounts & Keys** in the left sidebar and click **+ Add Account**.
2. Fill in the **Basic Info** tab:
   - **Platform**: Choose `GitHub`, `Gitee`, `GitCode`, `GitLab`, or `Gitea`.
   - **Protocol**: Keep **`SSH Key (Recommended)`** unless your corporate network blocks port `22` (`HTTPS PAT`).
   - **Account Label**: Any friendly label you recognize immediately (for example `GitHub - Personal` or `GitLab - Work`).
   - **Username (`@handle`)**: Your platform login handle (used during cross-verification).
   - **Commit Email**: The dedicated email address for commits in repositories bound to this account.
3. Click **Save & Configure Isolation**. GitID generates a dedicated `ed25519` key pair, writes an isolated `~/.ssh/config` host alias block, and saves a backup snapshot.

### 3.2 Add Your Public Key to the Platform & Trust Host Fingerprints
1. Click the saved account card to open its drawer and switch to the **SSH Key** tab.
2. Click **Copy Public Key** (or click **Import Existing Machine Keys** at the top right of the Accounts page to inspect existing keys in `~/.ssh/`).
3. Click **Write Host Key Fingerprint** to pre-populate `known_hosts` so your first push never hangs on interactive host confirmation (for self-hosted Gitea domains, confirm the prompt on first connection).
4. Paste the public key on your Git platform's web settings:

| Platform | Web UI Path for SSH Public Keys |
| --- | --- |
| **GitHub** | Top-right Avatar -> `Settings` -> `SSH and GPG keys` -> `New SSH key` |
| **Gitee** | Top-right Avatar -> `Settings` -> `Security` -> `SSH Public Keys` -> Add key |
| **GitCode** | Top-right Avatar -> `Personal Settings` -> `SSH Public Keys` -> Add key |
| **GitLab** | Top-left Avatar -> `Preferences` -> `SSH Keys` -> `Add new key` |
| **Gitea (Self-hosted)** | Top-right Avatar -> `Settings` -> `SSH / GPG Keys` -> `Add Key` |

---

## 4. Obtaining Personal Access Tokens (PAT) Across All 5 Platforms

> **Why is a PAT needed and how is it stored?**  
> - **Identity Cross-Verification**: Clicking **Run SSH + Token Dual Check** calls the platform API with your PAT to verify that the authenticated API user matches the SSH handshake user, catching mismatched keys immediately.  
> - **In-App PR & Issue Workflows**: Fetching PRs/Issues across platforms, reading conversation threads, posting identity-isolated replies, and closing merged PRs inside **PR / Issue Inbox** all rely on your saved PAT.  
> - **Secure Storage**: PATs are **never written in plaintext** to config files or repositories. They are stored encrypted in your native OS credential vault (macOS Keychain, Windows Credential Manager, or Linux Secret Service).

### 4.1 Platform PAT Summary Table

| Platform | Token Creation Page | Recommended Scopes | Notes |
| --- | --- | --- | --- |
| **GitHub** | `Settings -> Developer settings -> Personal access tokens` | **Classic**: `repo` + `read:user`<br/>**Fine-grained**: `Pull requests` (R/W) + `Issues` (R/W) + `Metadata` (R/O) | Use `public_repo` + `read:user` if working exclusively with public repos; Classic is fastest to set up |
| **Gitee** | `Settings -> Security -> Private Tokens -> Generate new token` | `user_info`, `projects`, `pull_requests`, `issues` | The secret token is shown once after password confirmation; copy it immediately |
| **GitCode** | `Personal Settings -> Access Tokens -> Create Token` | User profile read + repository / PR / Issue read-write | If the API fluctuates, GitID automatically degrades to direct web links without affecting SSH pushes |
| **GitLab** | `Preferences -> Access Tokens -> Add new token` | `api` (or `read_user` + `read_api` for identity check & read-only listing) | Works with both `gitlab.com` and self-hosted GitLab domains (auto-derives `/api/v4`) |
| **Gitea (Self-hosted)** | `Settings -> Applications -> Manage Access Tokens` | `read:user`, `write:repository`, `write:issue` | Designed for NAS or private self-hosted Gitea deployments |

### 4.2 Step-by-Step Instructions per Platform

#### 1. GitHub
- **Option A: Personal access tokens (classic) (Recommended)**
  1. Sign in to GitHub, click your top-right avatar -> **`Settings`**.
  2. Scroll down the left sidebar and open **`Developer settings`**.
  3. Expand **`Personal access tokens`** -> click **`Tokens (classic)`**.
  4. Click **`Generate new token`** -> **`Generate new token (classic)`**.
  5. Enter a note such as `GitID-Desktop` and choose an expiration window.
  6. Check **`repo`** (or `public_repo` for public repos only) and **`read:user`**.
  7. Click **`Generate token`** and copy the `ghp_...` token.
- **Option B: Fine-grained tokens**
  1. Select **`Fine-grained tokens`** -> **`Generate new token`**.
  2. Choose `All repositories` or select specific repositories under `Repository access`.
  3. Under `Repository permissions`, set **`Pull requests`** to **`Read and write`**, **`Issues`** to **`Read and write`**, and keep **`Metadata`** as **`Read-only`**.
  4. Generate and copy the `github_pat_...` token.

#### 2. Gitee
1. Sign in to Gitee and click your top-right avatar -> **`Settings`**.
2. Under Security in the left menu, open **`Private Tokens`** -> click **`Generate New Token`**.
3. Enter a description (for example `GitID-Desktop`) and check **`user_info`**, **`projects`**, **`pull_requests`**, and **`issues`**.
4. Submit, confirm your account password, and copy the generated token right away.

#### 3. GitCode
1. Sign in to GitCode and click your top-right avatar -> **`Personal Settings`**.
2. Open **`Access Tokens`** in the left navigation -> click **`Create New Access Token`**.
3. Give it a name, set an expiration date, and grant **user profile read** plus **repository / PR / Issue read-write** permissions, then copy the token.
4. Note: Whenever GitCode's open API experiences temporary instability, GitID shows a non-blocking banner with direct **Open in Browser** links while SSH pushes continue unaffected.

#### 4. GitLab (gitlab.com & Self-Hosted)
1. Sign in to GitLab and click your top-left avatar -> **`Preferences`**.
2. Open **`Access Tokens`** in the left sidebar -> click **`Add new token`**.
3. Enter a token name, pick an expiration date, and select scopes:
   - Check **`api`** if you want to post comments and close Merge Requests inside GitID;
   - Check **`read_user`** + **`read_api`** if you only want identity verification and read-only inbox listing.
4. Click **`Create personal access token`** and copy the token.

#### 5. Gitea (Self-Hosted)
1. Sign in to your Gitea instance and open top-right avatar -> **`Settings`**.
2. Switch to the **`Applications`** tab and scroll to **`Manage Access Tokens`**.
3. Enter a token name and select **`read:user`**, **`write:repository`**, and **`write:issue`**.
4. Click **`Generate Token`** and copy the token immediately.

### 4.3 Save the PAT in GitID & Run Dual Verification
1. Return to **Accounts & Keys**, click your account card, and switch to the **Token & Verification** tab.
2. Paste your token into the **Platform Personal Access Token (PAT)** field (make sure there are no leading/trailing spaces).
3. Click **Run SSH + Token Dual Check**. GitID securely saves the token to your OS vault and tests both the SSH alias handshake and the platform API identity.
4. Once you see the green **`Match Verified`** summary, both code pushes and PR inbox actions are ready.
   > If verification reports `401 Unauthorized` (expired or mistyped token), `403 Forbidden` (missing required scopes), or a username mismatch (key and token belong to different accounts), regenerate or verify the account on the web and re-run the check.

---

## 5. Bind Existing Folders or Clone with an Identity

### Option A: Repository Already Exists Locally
1. Go to **Projects & Guard** -> click **+ Add Existing Project**.
2. Browse to the repository root folder containing `.git` (for instance `gitid-desktop`, not an outer workspace parent folder).
3. Select the owning account from the dropdown.
4. Keep the recommended protections enabled:
   - **`Switch origin to dedicated isolated SSH channel`**
   - **`Install pre-push guard immediately (Husky compatible)`**
5. Click **Confirm & Apply Protection**. The project badge turns green (**`Protected & Locked`**).

### Option B: Clone a New Repository
1. Click **+ Clone with Identity** in the top bar (or inside **Projects & Guard**).
2. Paste the SSH or HTTPS URL, choose the target account and destination folder, and click **Start Clone**.
3. Local `user.name` / `user.email` and the `pre-push` guard are configured automatically upon completion.

> **Your daily workflow stays unchanged**: Keep branching, merging, committing, pulling, and pushing inside IntelliJ IDEA, VS Code, or Terminal. If someone accidentally alters the local email or remote URL, the `pre-push` hook stops the push before any wrong commit leaves your machine.

---

## 6. Multi-Platform Sync & In-App PR / Issue Workflows

### 6.1 Configure 1-Primary-N-Targets Distribution
1. Open **Multi-Platform & PR** in the left sidebar and stay on the **1-Primary-N-Targets** tab.
2. Pick your bound project in the top project selector.
3. Click **+ Add Target** to configure your remotes:
   - **`Primary Maintainer`**: The single source of truth for daily development.
   - **`Mirror Backup (Read-Only)`**: Ideal for syncing branches and tags from your primary platform (such as GitHub) out to secondary mirrors (such as Gitee and GitCode). Supports **Dry-Run Preview** and prompts before deleting remote branches/tags.
   - **`Independent`**: Checks remote commits before pushing and pauses safely on divergence.
4. After local commits are ready, click **Push to All N Targets**:
   - Inspect the per-platform push report and post-sync **Governance Diff Checklist** (branch protection rules, webhooks, templates);
   - Click **Set as Primary** on any secondary card whenever you want a lossless primary handoff.

### 6.2 Receive, Reply & Safely Merge PRs / Issues Inside GitID

> **Prerequisites**: The project must be bound under **Projects & Guard**, and each platform account you want to sync in the inbox must have a valid PAT saved under **Token & Verification**.

#### Step 1: Refresh & Aggregate Inbox Items
1. Switch to the **PR / Issue Inbox** sub-tab under **Multi-Platform & PR**.
2. Select **`All Bound Projects`** or a specific project, then click **Refresh Inbox**.
3. GitID aggregates open PRs and Issues across GitHub, Gitee, GitCode, GitLab, and Gitea sorted by update time.
   - If any target lacks a PAT or encounters API downtime, a notice banner appears with a one-click **Open in Browser** fallback button.

#### Step 2: Read Threads & Post Identity-Isolated Replies
1. Click **View Thread** on any card to inspect the full comment history.
2. Type your reply in the card's inline input field and click **Send Reply**:
   - GitID automatically authenticates with the exact isolated account tied to that platform remote, preventing cross-account comment leaks.

#### Step 3: Safe 4-Step Author-Preserving Merge (Preventing Multi-Remote Divergence)

> ⚠️ **Crucial Anti-Divergence Rule**:  
> When using 1-Primary-N-Targets distribution, **never click Merge directly on a mirror platform's web UI** (such as Gitee or GitCode)! Doing so creates a merge commit on the mirror that your primary platform does not have, blocking subsequent mirror pushes.

Follow this **4-step loop** inside GitID instead:
1. **Ensure a clean local working tree on your main branch**: Commit or stash pending changes and make sure you are checked out on your main branch (for example `main`).
2. **Click `Pull & Merge Locally (Keep Author)` on the PR card**:
   - GitID fetches the PR head ref (`refs/pull/<num>/head` on GitHub/Gitee/GitCode/Gitea or `refs/merge-requests/<num>/head` on GitLab) into a local review branch `gitid/pr-<platform>-<num>`;
   - It then runs `git merge --no-ff`, preserving the contributor's original commit authorship and history cleanly;
   - If a merge conflict occurs, GitID safely runs `git merge --abort` and leaves the review branch `gitid/pr-...` intact so you can resolve it calmly in your IDE.
3. **Push to all platforms**: Switch back to **1-Primary-N-Targets** and click **Push to All N Targets** so every remote shares identical history.
4. **Thank & Close**: Return to **PR / Issue Inbox** and click **Thank & Close** to post an appreciation note and close the upstream PR.

#### Step 4: Opening a Brand-New Pull Request
- GitID's in-app inbox is focused on receiving, commenting, local author-preserving merges, and closing incoming PRs.
- To **open a new PR** from your own branch, create and push your feature branch from IntelliJ IDEA, VS Code, or Terminal (protected by your GitID guard), then create the Pull Request / Merge Request on the platform's web page.

---

## 7. Snapshots, Themes, Remote Updates & Dual-Mode Uninstall

### 7.1 Snapshots & Atomic Rollback
Every modification to `~/.ssh/config`, `known_hosts`, or repository `pre-push` hooks captures an automatic pre-edit backup. Open **Snapshots & Undo** (or click **`Snapshot #N`** in the top bar), inspect the affected files, and click **Rollback to This Snapshot** to restore everything atomically.

### 7.2 Appearance & Remote Updates
Open **Settings**:
- **Themes & Motion**: Switch among **`suncall`**, **`mooncall`**, **`midnight-blue`**, **`mist-gray`**, and **`clear-white`**, enable **Follow System Appearance** (separate day/night themes), **Reduce Motion**, and **Beginner-Friendly Labels**.
- **Remote Updates**: Run **Check for Updates**, choose preferred mirror channels (Auto / Gitee / GitHub), inspect changelogs, skip optional versions, or follow mandatory security updates verified with `SHA-256`.

### 7.3 Clean Dual-Mode Uninstall
Preview changes first inside **Settings -> Maintenance & Uninstall**, then choose:
- **Keep Local Data**: Preserves accounts metadata, project bindings, preferences, and snapshots so reinstalling restores your setup automatically (optionally strips managed SSH blocks and hooks).
- **Purge All Data**: Removes GitID's `~/.ssh/config` managed block, removes `pre-push` guards across bound repos, clears stored PATs from the OS keychain, and deletes the local data directory.

---

## 8. Plain-English Error Troubleshooting Table

| Error Message | What Actually Happened | How to Fix It |
| --- | --- | --- |
| `Permission denied (publickey)` | Your SSH public key is not added to the platform, or was pasted under another account | Open **Accounts & Keys -> SSH Key -> Copy Public Key**, verify it is pasted into the right account, and re-test |
| `401 Unauthorized` / PAT verification failed | Token expired, copied with extra whitespace, or belongs to a different handle | Generate a fresh PAT per Section 4, paste into **Token & Verification**, and re-run Dual Check |
| `403` when replying or closing PR | PAT is missing write permissions for PRs or Issues | Re-create the PAT with `repo` / `api` / `pull_requests` / `write:issue` scopes and update it in GitID |
| `remote: Permission to X denied to Y` (403) | Cached HTTPS credentials from another account collided with this push | Switch the bound project to its dedicated **SSH isolated channel** in **Projects & Guard** |
| `Host key verification failed` | First SSH connection to that host without a saved fingerprint in `known_hosts` | Click **Write Host Key Fingerprint** in the account's **SSH Key** tab |
| `non-fast-forward` / divergence paused | Remote branch has commits missing locally (e.g. merged directly on web UI) | Do not force-push! Pull & merge in your IDE first, or use GitID's 4-step local merge loop |
| `pre-push` guard rejected push | Repo-local commit email or remote target mismatches the bound account | Check the Chinese/English hint printed by the hook and repair the binding in **Projects & Guard** |
