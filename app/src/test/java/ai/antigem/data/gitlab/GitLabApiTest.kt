package ai.antigem.data.gitlab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitLabApiTest {
    @Test
    fun parsesAccountAndUsesCommitEmailForCommits() {
        val account = GitLabApi.parseAccount(
            """
            {
              "id": 1234567,
              "username": "yen",
              "name": "Yên Hồ",
              "email": "yen@example.com",
              "commit_email": "1234567-yen@users.noreply.gitlab.com",
              "avatar_url": "https://gitlab.com/uploads/avatar.png",
              "web_url": "https://gitlab.com/yen",
              "bio": "Android dev",
              "organization": "AntiGem",
              "location": "Vietnam",
              "website_url": "https://example.com",
              "created_at": "2020-01-02T03:04:05.000Z"
            }
            """.trimIndent()
        )

        requireNotNull(account)
        assertEquals("yen", account.login)
        assertEquals(1234567L, account.id)
        assertEquals("Yên Hồ", account.name)
        assertEquals("yen@example.com", account.email)
        assertEquals("1234567-yen@users.noreply.gitlab.com", account.commitEmail)
        assertEquals("https://gitlab.com/yen", account.htmlUrl)
        assertEquals("AntiGem", account.company)
        assertEquals("Vietnam", account.location)
        assertEquals("https://example.com", account.website)
        assertEquals("2020-01-02T03:04:05.000Z", account.createdAt)
        assertEquals("1234567-yen@users.noreply.gitlab.com", account.noreplyEmail)
    }

    @Test
    fun fallsBackWhenAccountFieldsAreMissing() {
        val account = GitLabApi.parseAccount("""{"id":7,"username":"octocat"}""")

        requireNotNull(account)
        assertEquals("https://gitlab.com/octocat", account.htmlUrl)
        assertNull(account.name)
        assertNull(account.email)
        assertNull(account.commitEmail)
        assertEquals("7-octocat@users.noreply.gitlab.com", account.noreplyEmail)
    }

    @Test
    fun parsesProjectsIncludingVisibilityForkAndArchive() {
        val repos = GitLabApi.parseRepos(
            """
            [
              {
                "id": 1,
                "name": "app",
                "path": "app",
                "path_with_namespace": "yen/app",
                "description": "The app",
                "visibility": "private",
                "web_url": "https://gitlab.com/yen/app",
                "http_url_to_repo": "https://gitlab.com/yen/app.git",
                "last_activity_at": "2026-01-02T03:04:05.000Z",
                "star_count": 4,
                "archived": false,
                "forked_from_project": {"id": 2},
                "namespace": {"full_path": "yen", "path": "yen"}
              },
              {
                "id": 2,
                "name": "docs",
                "path": "docs",
                "path_with_namespace": "team/docs",
                "visibility": "internal",
                "web_url": "https://gitlab.com/team/docs",
                "http_url_to_repo": "https://gitlab.com/team/docs.git",
                "archived": true,
                "namespace": {"path": "team"}
              },
              {
                "id": 3,
                "name": "site",
                "path": "site",
                "path_with_namespace": "yen/site",
                "visibility": "public",
                "web_url": "https://gitlab.com/yen/site",
                "http_url_to_repo": "https://gitlab.com/yen/site.git",
                "namespace": {"full_path": "yen"}
              },
              {"id": 4}
            ]
            """.trimIndent()
        )

        assertEquals(3, repos.size)
        val app = repos[0]
        assertEquals("yen/app", app.fullName)
        assertEquals("app", app.name)
        assertEquals("yen", app.owner)
        assertEquals("The app", app.description)
        assertEquals("private", app.visibility)
        assertTrue(app.isPrivate)
        assertTrue(app.isFork)
        assertFalse(app.isArchived)
        assertEquals(4, app.stars)
        assertEquals("2026-01-02T03:04:05.000Z", app.pushedAt)
        assertEquals("https://gitlab.com/yen/app.git", app.cloneUrl)

        val docs = repos[1]
        assertEquals("team", docs.owner)
        assertEquals("internal", docs.visibility)
        assertTrue(docs.isPrivate)
        assertTrue(docs.isArchived)
        assertFalse(docs.isFork)

        assertFalse(repos[2].isPrivate)
        assertEquals("https://gitlab.com/yen/site.git", repos[2].cloneUrl)
    }

    @Test
    fun buildsFallbackProjectUrls() {
        val repo = GitLabApi.parseRepos(
            """[{"name":"app","path":"app","path_with_namespace":"team/app","visibility":"public"}]"""
        ).single()

        assertEquals("https://gitlab.com/team/app", repo.htmlUrl)
        assertEquals("https://gitlab.com/team/app.git", repo.cloneUrl)
    }

    @Test
    fun malformedBodiesGiveNoAccountOrProjects() {
        assertNull(GitLabApi.parseAccount("not json"))
        assertNull(GitLabApi.parseAccount("[]"))
        assertNull(GitLabApi.parseAccount("""{"id":1}"""))
        assertTrue(GitLabApi.parseRepos("not json").isEmpty())
        assertTrue(GitLabApi.parseRepos("""{"message":"nope"}""").isEmpty())
    }

    @Test
    fun readsErrorMessageStringsAndArrays() {
        assertEquals("401 Unauthorized", GitLabApi.errorMessage("""{"message":"401 Unauthorized"}"""))
        assertEquals(
            "name can't be blank; path can't be blank",
            GitLabApi.errorMessage("""{"message":["name can't be blank","path can't be blank"]}""")
        )
        assertEquals("invalid_token", GitLabApi.errorMessage("""{"error":"invalid_token"}"""))
        assertNull(GitLabApi.errorMessage("""{"message":{"name":["is invalid"]}}"""))
        assertNull(GitLabApi.errorMessage("<html>502 Bad Gateway</html>"))
    }
}
