/*
 * Header Doc:
 * - Purpose: Deterministic offline Robolectric and coroutine unit tests for UpdateRepository version comparison, GitHub releases parsing/edition selection, error handling, HTTPS validation, file size formatting, and installer/permission intents.
 * - Used by: Gradle unit test suite (testFullDebugUnitTest, testLiteDebugUnitTest).
 * - Dependencies: UpdateRepository, ReleaseInfo, UpdateCheckResult, android.provider.Settings, JUnit 4, Robolectric (SDK 34), AndroidX Test Core, kotlinx-coroutines-test.
 * - Public entries: UpdateRepositoryTest.
 * - Side effects: Uses injected offline httpFetcher, uriProvider, and StandardTestDispatcher (zero real network or filesystem side effects).
 */
package com.gomzen.launcher.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateRepositoryTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    // --- Version comparison tests ---

    @Test
    fun isNewerVersion_handlesPrereleaseEditionSuffixAndNumericTuples() {
        assertTrue(UpdateRepository.isNewerVersion("v0.4-beta", "beta v0.3"))
        assertTrue(UpdateRepository.isNewerVersion("v0.4-beta", "beta v0.3-lite"))
        assertFalse(UpdateRepository.isNewerVersion("v0.3-beta", "beta v0.3-lite"))
        assertEquals(0, UpdateRepository.compareVersions("v0.3-beta", "beta v0.3-lite"))
        assertTrue(UpdateRepository.isNewerVersion("v0.3", "beta v0.3"))
        assertTrue(UpdateRepository.isNewerVersion("v0.3.1-beta", "beta v0.3"))
        assertFalse(UpdateRepository.isNewerVersion("v0.2-beta", "beta v0.3"))
        assertTrue(UpdateRepository.isNewerVersion("v1.0.0", "v0.9-beta"))

        // Additional ordering guarantees across prerelease stages and double-digit minor versions.
        assertTrue(UpdateRepository.isNewerVersion("v0.4-beta", "v0.4-alpha"))
        assertTrue(UpdateRepository.isNewerVersion("v0.4-rc1", "v0.4-beta"))
        assertTrue(UpdateRepository.isNewerVersion("v0.4", "v0.4-rc1"))
        assertTrue(UpdateRepository.isNewerVersion("v0.10-beta", "v0.9-beta"))
        assertEquals(0, UpdateRepository.compareVersions("v0.4-beta", "beta v0.4-full"))
    }

    // --- Release parsing & edition selection tests ---

    @Test
    fun checkForUpdate_fullEdition_picksFullApkAndSkipsDrafts() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var requestedUrl: String? = null
        val repo = UpdateRepository(
            context = context,
            isFullEdition = true,
            currentVersionName = "beta v0.3",
            ioDispatcher = dispatcher,
            httpFetcher = { url ->
                requestedUrl = url
                MULTI_RELEASE_JSON
            },
        )

        val result = repo.checkForUpdate()

        assertEquals(UpdateRepository.RELEASES_API_URL, requestedUrl)
        assertTrue("Expected UpdateAvailable but got $result", result is UpdateCheckResult.UpdateAvailable)
        val release = (result as UpdateCheckResult.UpdateAvailable).release
        assertEquals("v0.4-beta", release.tagName)
        assertEquals("beta v0.4", release.versionName)
        assertEquals("In-app updater and stability fixes.", release.releaseNotes)
        assertEquals("gomzen-launcher-v0.4-beta-full.apk", release.assetName)
        assertEquals(
            "https://github.com/rizkysanjaya/gomzen-launcher/releases/download/v0.4-beta/gomzen-launcher-v0.4-beta-full.apk",
            release.downloadUrl,
        )
        assertEquals(5_033_164L, release.assetSizeBytes)
        assertEquals("https://github.com/rizkysanjaya/gomzen-launcher/releases/tag/v0.4-beta", release.htmlUrl)
        assertTrue(release.isPrerelease)
    }

    @Test
    fun checkForUpdate_liteEdition_picksLiteApkAndSkipsDrafts() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repo = UpdateRepository(
            context = context,
            isFullEdition = false,
            currentVersionName = "beta v0.3-lite",
            ioDispatcher = dispatcher,
            httpFetcher = { MULTI_RELEASE_JSON },
        )

        val result = repo.checkForUpdate()

        assertTrue("Expected UpdateAvailable but got $result", result is UpdateCheckResult.UpdateAvailable)
        val release = (result as UpdateCheckResult.UpdateAvailable).release
        assertEquals("v0.4-beta", release.tagName)
        assertEquals("gomzen-launcher-v0.4-beta-lite.apk", release.assetName)
        assertEquals(
            "https://github.com/rizkysanjaya/gomzen-launcher/releases/download/v0.4-beta/gomzen-launcher-v0.4-beta-lite.apk",
            release.downloadUrl,
        )
        assertEquals(4_823_450L, release.assetSizeBytes)
    }

    @Test
    fun checkForUpdate_returnsUpToDate_whenCurrentMatchesLatest() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repo = UpdateRepository(
            context = context,
            isFullEdition = false,
            currentVersionName = "beta v0.4-lite",
            ioDispatcher = dispatcher,
            httpFetcher = { MULTI_RELEASE_JSON },
        )

        val result = repo.checkForUpdate()

        assertEquals(UpdateCheckResult.UpToDate("beta v0.4-lite"), result)
    }

    @Test
    fun checkForUpdate_fallsBackToGenericApk_whenNoEditionSpecificAssetExists() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val legacyJson = """
            [
              {
                "tag_name": "v0.2-beta",
                "name": null,
                "body": "Legacy single-APK release",
                "draft": false,
                "prerelease": true,
                "html_url": "https://github.com/rizkysanjaya/gomzen-launcher/releases/tag/v0.2-beta",
                "assets": [
                  {
                    "name": "gomzen-launcher-v0.2-beta.apk",
                    "size": 3145728,
                    "browser_download_url": "https://github.com/rizkysanjaya/gomzen-launcher/releases/download/v0.2-beta/gomzen-launcher-v0.2-beta.apk"
                  }
                ]
              }
            ]
        """.trimIndent()

        val repo = UpdateRepository(
            context = context,
            isFullEdition = false,
            currentVersionName = "beta v0.1-lite",
            ioDispatcher = dispatcher,
            httpFetcher = { legacyJson },
        )

        val result = repo.checkForUpdate()

        assertTrue("Expected UpdateAvailable but got $result", result is UpdateCheckResult.UpdateAvailable)
        val release = (result as UpdateCheckResult.UpdateAvailable).release
        assertEquals("v0.2-beta", release.tagName)
        assertEquals("v0.2-beta", release.versionName)
        assertEquals("gomzen-launcher-v0.2-beta.apk", release.assetName)
    }

    @Test
    fun checkForUpdate_returnsError_onHttpFailureOrMalformedJson() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)

        val httpErrorRepo = UpdateRepository(
            context = context,
            ioDispatcher = dispatcher,
            httpFetcher = { throw IllegalStateException("HTTP 503 from GitHub releases API") },
        )
        val httpError = httpErrorRepo.checkForUpdate()
        assertTrue(httpError is UpdateCheckResult.Error)
        assertTrue((httpError as UpdateCheckResult.Error).message.contains("503"))

        val jsonErrorRepo = UpdateRepository(
            context = context,
            ioDispatcher = dispatcher,
            httpFetcher = { "{not-a-json-array" },
        )
        val jsonError = jsonErrorRepo.checkForUpdate()
        assertTrue(jsonError is UpdateCheckResult.Error)
        assertTrue((jsonError as UpdateCheckResult.Error).message.isNotBlank())
    }

    @Test
    fun downloadApk_rejectsNonHttpsUrl() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repo = UpdateRepository(context = context, ioDispatcher = dispatcher)
        val insecureRelease = ReleaseInfo(
            tagName = "v0.4-beta",
            versionName = "beta v0.4",
            releaseNotes = "",
            downloadUrl = "http://example.com/app.apk",
            assetName = "app.apk",
            assetSizeBytes = 1024L,
            htmlUrl = "https://github.com/rizkysanjaya/gomzen-launcher/releases/tag/v0.4-beta",
            isPrerelease = true,
        )

        val result = repo.downloadApk(insecureRelease) { _, _ -> }

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    // --- Formatting & Intent helper tests ---

    @Test
    fun formatFileSize_formatsBytesKilobytesAndMegabytes() {
        assertEquals("0 B", UpdateRepository.formatFileSize(0L))
        assertEquals("0 B", UpdateRepository.formatFileSize(-12L))
        assertEquals("512 B", UpdateRepository.formatFileSize(512L))
        assertEquals("820 KB", UpdateRepository.formatFileSize(820L * 1024L))
        assertEquals("1.0 MB", UpdateRepository.formatFileSize(1024L * 1024L))
        assertEquals("4.8 MB", UpdateRepository.formatFileSize(5_033_164L))
    }

    @Test
    fun createUnknownSourcesIntent_targetsAppPackageWithNewTaskFlag() {
        val repo = UpdateRepository(context = context)

        val intent = repo.createUnknownSourcesIntent()

        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, intent.action)
        assertEquals("package:${context.packageName}", intent.data?.toString())
        assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun createInstallIntent_buildsFileProviderViewIntentForCachedApk() {
        val expectedAuthority = "${context.packageName}.fileprovider"
        val apkFile = File(File(context.cacheDir, "updates"), "gomzen-launcher-v0.4-beta-full.apk")
        val expectedUri = Uri.parse("content://$expectedAuthority/updates/${apkFile.name}")
        var capturedAuthority: String? = null
        var capturedFile: File? = null

        val repo = UpdateRepository(
            context = context,
            uriProvider = { _, authority, file ->
                capturedAuthority = authority
                capturedFile = file
                expectedUri
            },
        )

        val intent = repo.createInstallIntent(apkFile)

        assertEquals(expectedAuthority, capturedAuthority)
        assertEquals(apkFile, capturedFile)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertEquals(expectedUri, intent.data)
        assertTrue((intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    companion object {
        private val MULTI_RELEASE_JSON = """
            [
              {
                "tag_name": "v0.5-beta",
                "name": "Draft v0.5",
                "body": "Unpublished draft release",
                "draft": true,
                "prerelease": true,
                "html_url": "https://github.com/rizkysanjaya/gomzen-launcher/releases/tag/v0.5-beta",
                "assets": [
                  {
                    "name": "gomzen-launcher-v0.5-beta-full.apk",
                    "size": 5200000,
                    "browser_download_url": "https://github.com/rizkysanjaya/gomzen-launcher/releases/download/v0.5-beta/gomzen-launcher-v0.5-beta-full.apk"
                  },
                  {
                    "name": "gomzen-launcher-v0.5-beta-lite.apk",
                    "size": 5000000,
                    "browser_download_url": "https://github.com/rizkysanjaya/gomzen-launcher/releases/download/v0.5-beta/gomzen-launcher-v0.5-beta-lite.apk"
                  }
                ]
              },
              {
                "tag_name": "v0.3-beta",
                "name": "beta v0.3",
                "body": "Previous release",
                "draft": false,
                "prerelease": true,
                "html_url": "https://github.com/rizkysanjaya/gomzen-launcher/releases/tag/v0.3-beta",
                "assets": [
                  {
                    "name": "gomzen-launcher-v0.3-beta-full.apk",
                    "size": 4500000,
                    "browser_download_url": "https://github.com/rizkysanjaya/gomzen-launcher/releases/download/v0.3-beta/gomzen-launcher-v0.3-beta-full.apk"
                  }
                ]
              },
              {
                "tag_name": "v0.4-beta",
                "name": "beta v0.4",
                "body": "In-app updater and stability fixes.",
                "draft": false,
                "prerelease": true,
                "html_url": "https://github.com/rizkysanjaya/gomzen-launcher/releases/tag/v0.4-beta",
                "assets": [
                  {
                    "name": "checksums.txt",
                    "size": 256,
                    "browser_download_url": "https://github.com/rizkysanjaya/gomzen-launcher/releases/download/v0.4-beta/checksums.txt"
                  },
                  {
                    "name": "gomzen-launcher-v0.4-beta-lite.apk",
                    "size": 4823450,
                    "browser_download_url": "https://github.com/rizkysanjaya/gomzen-launcher/releases/download/v0.4-beta/gomzen-launcher-v0.4-beta-lite.apk"
                  },
                  {
                    "name": "gomzen-launcher-v0.4-beta-full.apk",
                    "size": 5033164,
                    "browser_download_url": "https://github.com/rizkysanjaya/gomzen-launcher/releases/download/v0.4-beta/gomzen-launcher-v0.4-beta-full.apk"
                  }
                ]
              }
            ]
        """.trimIndent()
    }
}
