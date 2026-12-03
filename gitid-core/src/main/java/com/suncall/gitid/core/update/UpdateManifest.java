package com.suncall.gitid.core.update;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

/**
 * Remote update manifest JSON contract hosted on Gitee / GitHub releases or raw repo files.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record UpdateManifest(
        String latestVersion,
        String minSupportedVersion,
        List<String> forceUpdateVersions,
        String releaseDate,
        Map<String, String> releaseNotesUrl,
        List<String> changelog,
        Map<String, PackageAsset> packages
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PackageAsset(
            String urlGitee,
            String urlGithub,
            String sha256
    ) {
    }
}
