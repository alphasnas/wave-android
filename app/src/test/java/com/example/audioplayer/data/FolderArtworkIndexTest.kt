package com.example.audioplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FolderArtworkIndexTest {
    @Test
    fun numberedMediaAndPhotoFoldersCanShareAParent() {
        val index = FolderArtworkIndex(
            mapOf(".Audio/Book A/02. 사진" to mapOf("표지" to "book-cover")),
            mapOf(".Audio/Book A/01. 음원" to listOf("chapter"))
        )
        assertEquals("book-cover", index.find(".Audio/Book A/01. 음원", "chapter", "chapter.mp3"))
    }

    @Test
    fun sharedGalleryMatchesTheBookNameAndDoesNotCrossBooks() {
        val index = FolderArtworkIndex(
            mapOf(
                ".Audio/Art/Book-A" to mapOf("cover" to "a", "Chapter_1" to "a1"),
                ".Audio/Art/Book B" to mapOf("cover" to "b", "Chapter_1" to "b1")
            ),
            mapOf(
                ".Audio/Audio/Book A/tracks" to listOf("Chapter 1", "Chapter 2"),
                ".Audio/Audio/Book B/tracks" to listOf("Chapter 1", "Chapter 2")
            )
        )
        assertEquals("a1", index.find(".Audio/Audio/Book A/tracks", "Chapter 1"))
        assertEquals("b", index.find(".Audio/Audio/Book B/tracks", "Chapter 2"))
    }

    @Test
    fun searchesAllBranchesWhenTheNearestScopeContainsOnlyOneImageFolder() {
        val index = FolderArtworkIndex(
            mapOf(".Audio/Series/Book B/photos" to mapOf("Chapter 1" to "chapter", "cover" to "book")),
            mapOf(".Audio/Series/Book A/tracks" to listOf("Chapter 1"))
        )
        assertEquals("chapter", index.find(".Audio/Series/Book A/tracks", "Chapter 1"))
    }

    @Test
    fun unknownImageFolderCanMatchATrackWithinOneBook() {
        val index = FolderArtworkIndex(
            mapOf(
                ".Audio/Book/Extras" to mapOf("First Preview" to "image")
            ),
            mapOf(".Audio/Book/tracks" to listOf("First_Preview"))
        )
        assertEquals("image", index.find(".Audio/Book/tracks", "First_Preview"))
    }

    @Test
    fun fullMediaExtensionWinsOverGenericMatchingStem() {
        val index = FolderArtworkIndex(
            mapOf(".Audio/Book" to mapOf("First" to "generic", "First.mp3" to "mp3", "First.mp4" to "mp4")),
            mapOf(".Audio/Book" to listOf("First"))
        )
        assertEquals("mp3", index.find(".Audio/Book", "First", "First.mp3"))
    }

    @Test
    fun theRegisteredRootCanProvideTheLastFallback() {
        val index = FolderArtworkIndex(
            mapOf(".Audio/Pictures" to mapOf("cover" to "root-cover")),
            mapOf(".Audio/A/tracks" to listOf("one"), ".Audio/B/tracks" to listOf("two"))
        )
        assertEquals("root-cover", index.find(".Audio/A/tracks", "one"))
        assertEquals("root-cover", index.find(".Audio/B/tracks", "two"))
    }

    @Test
    fun imagesNextToTheTrackStillProvideAFallback() {
        val index = FolderArtworkIndex(
            mapOf(".Audio/Book" to mapOf("page2" to "second", "page1" to "first")),
            mapOf(".Audio/Book" to listOf("one"))
        )
        assertEquals("first", index.find(".Audio/Book", "one"))
    }

    @Test
    fun multipleImagesAtTheWorkRootCoverTracksInNestedAudioFolders() {
        val folder = ".Audio/Work/mp3/CD 1"
        val index = FolderArtworkIndex(
            mapOf(".Audio/Work" to mapOf("page2" to "second", "page1" to "first")),
            mapOf(folder to listOf("scene1", "scene2"))
        )
        assertEquals("first", index.find(folder, "scene2"))
    }

    @Test
    fun japaneseAndKoreanGalleryNamesCanIncludeOtherWords() {
        val folder = ".Audio/Work/mp3/CD 1"
        val index = FolderArtworkIndex(
            mapOf(
                ".Audio/Work/特典・表紙イラスト/画像" to mapOf("ジャケット" to "front"),
                ".Audio/Work/특전 일러" to mapOf("page1" to "another")
            ),
            mapOf(folder to listOf("scene1"))
        )
        assertEquals("front", index.find(folder, "scene1"))
    }

    @Test
    fun artworkInAnUnlabelledSiblingBranchCanCoverOneNearbyWork() {
        val folder = ".Audio/Work/Disc files/mp3"
        val index = FolderArtworkIndex(
            mapOf(".Audio/Work/Extras/Part 1" to mapOf("00" to "front", "01" to "page")),
            mapOf(folder to listOf("scene1"), "OtherRoot/Unrelated/Audio" to listOf("scene1"))
        )
        assertEquals("front", index.find(folder, "scene1"))
        assertNull(index.find("OtherRoot/Unrelated/Audio", "scene1"))
    }

    @Test
    fun checksTheTrackFolderThenEachAncestor() {
        val series = ".Audio/시리즈"
        val first = "$series/1편/mp3"
        val second = "$series/2편/mp3"
        val third = "$series/3편/mp3"
        val index = FolderArtworkIndex(
            mapOf(
                first to mapOf("folder" to "local"),
                "$series/2편/이미지" to mapOf("cover" to "episode"),
                "$series/부록/스캔/원본" to mapOf("chapter" to "series")
            ),
            mapOf(first to listOf("chapter"), second to listOf("chapter"), third to listOf("chapter"))
        )
        assertEquals("local", index.find(first, "chapter"))
        assertEquals("episode", index.find(second, "chapter"))
        assertEquals("series", index.find(third, "chapter"))
    }

    @Test
    fun searchesSharedArtworkInADeepGalleryEvenWithSeveralEpisodes() {
        val series = ".Audio/시리즈"
        val first = "$series/1편/mp3"
        val second = "$series/2편/mp3"
        val index = FolderArtworkIndex(
            mapOf(
                "$series/부록/Images/원본" to mapOf("cover" to "series"),
                "$series/2편/사진" to mapOf("cover" to "second")
            ),
            mapOf(first to listOf("intro"), second to listOf("intro"))
        )
        assertEquals("series", index.find(first, "intro"))
        assertEquals("second", index.find(second, "intro"))
    }

    @Test
    fun aDeepImageUnderTheParentWinsOverAnExactMatchInAHigherScope() {
        val folder = ".Audio/시리즈/1편/mp3"
        val deepPath = (1..40).joinToString("/") { "폴더 $it" }
        val index = FolderArtworkIndex(
            mapOf(
                ".Audio/시리즈/1편/$deepPath" to mapOf("표지" to "near"),
                ".Audio/시리즈/공용" to mapOf("intro" to "far")
            ),
            mapOf(folder to listOf("intro.mp3"))
        )
        assertEquals("near", index.find(folder, "intro", "intro.mp3"))
    }

    @Test
    fun selectsOneImageFolderForAllTracksAndKeepsPerTrackImagesWithinIt() {
        val folder = ".Audio/Work/mp3"
        val index = FolderArtworkIndex(
            mapOf(
                ".Audio/Work/Album" to mapOf("cover" to "shared", "a" to "track-a", "b" to "track-b"),
                ".Audio/Work/Extras" to mapOf("c" to "track-c")
            ),
            mapOf(folder to listOf("a.mp3", "b.mp3", "c.mp3"))
        )
        assertEquals("shared", index.find(folder, "c", "c.mp3"))
        assertEquals("track-a", index.find(folder, "a", "a.mp3"))
        assertEquals("track-b", index.find(folder, "b", "b.mp3"))
    }

    @Test
    fun searchesDescendantsWhenTheTrackIsInTheRegisteredRoot() {
        val index = FolderArtworkIndex(
            mapOf(".Audio/시리즈/자료/하위/원본" to mapOf("cover" to "deep")),
            mapOf(".Audio" to listOf("intro.mp3"))
        )
        assertEquals("deep", index.find(".Audio", "intro", "intro.mp3"))
    }
}
