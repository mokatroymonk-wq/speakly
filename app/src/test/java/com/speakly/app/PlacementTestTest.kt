package com.speakly.app

import com.speakly.app.data.CefrLevel
import com.speakly.app.data.SelfLevel
import com.speakly.app.domain.PlacementTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlacementTestTest {

    private val basicAnswers = listOf(
        "My name is Ahmed.",
        "I am a teacher.",
        "I like football.",
        "I go to the park.",
        "Yes.",
        "No."
    )

    private val a2Answers = listOf(
        "My name is Ahmed and I am a teacher from Cairo.",
        "Yesterday I went to the market with my brother.",
        "My favorite place is the park near my house.",
        "I am going to visit my family this weekend.",
        "Yes I think English is important for my work.",
        "I will study English every day."
    )

    private val b1Answers = listOf(
        "My name is Ahmed and I work as a teacher in a primary school in Cairo, and I really enjoy helping children learn new things every day.",
        "Yesterday I went to the market with my brother because we wanted to buy fresh vegetables and fruit for the whole family.",
        "My favorite place in my city is the public library because it is quiet and comfortable, and I can read books there for hours.",
        "This weekend I am going to visit my family in the countryside, and we will probably have a big lunch together and talk for a long time.",
        "I think learning English is very important because it helps me find better work and communicate with people from different countries.",
        "If I had a free month, I would travel to a new country, learn about the culture, and practice my English with local people."
    )

    @Test
    fun `test has six questions and lasts about two minutes`() {
        assertEquals(6, PlacementTest.questions.size)
        assertEquals(listOf(1, 2, 3, 4, 5, 6), PlacementTest.questions.map { it.id })
        assertEquals(120, PlacementTest.TOTAL_SECONDS)
    }

    @Test
    fun `no answers gives A1`() {
        assertEquals(CefrLevel.A1, PlacementTest.estimateLevel(emptyList(), SelfLevel.BEGINNER))
        assertEquals(CefrLevel.A1, PlacementTest.estimateLevel(listOf("", "  "), SelfLevel.INTERMEDIATE))
    }

    @Test
    fun `short simple answers give A1`() {
        assertEquals(CefrLevel.A1, PlacementTest.estimateLevel(basicAnswers, SelfLevel.BEGINNER))
    }

    @Test
    fun `medium answers give A2`() {
        val scores = a2Answers.map { PlacementTest.scoreAnswer(it) }
        assertTrue("scores were $scores", scores.sum() in 9..19)
        assertEquals(CefrLevel.A2, PlacementTest.estimateLevel(a2Answers, SelfLevel.SOME))
    }

    @Test
    fun `rich answers give B1`() {
        val total = b1Answers.sumOf { PlacementTest.scoreAnswer(it) }
        assertTrue("total was $total", total >= 20)
        assertEquals(CefrLevel.B1, PlacementTest.estimateLevel(b1Answers, SelfLevel.INTERMEDIATE))
    }

    @Test
    fun `one long answer is not enough for B1`() {
        val level = PlacementTest.estimateLevel(listOf(b1Answers.first()), SelfLevel.INTERMEDIATE)
        assertTrue(level != CefrLevel.B1)
    }

    @Test
    fun `few answers cannot reach B1`() {
        val level = PlacementTest.estimateLevel(b1Answers.take(3), SelfLevel.INTERMEDIATE)
        assertEquals(CefrLevel.A2, level)
    }

    @Test
    fun `self level some bumps a borderline A1 to A2`() {
        val answers = listOf(
            "I like football very much.",
            "I go to work every day.",
            "My family is very nice.",
            "I drink tea in the morning.",
            "I have two brothers.",
            "I live in Cairo."
        )
        val total = answers.sumOf { PlacementTest.scoreAnswer(it) }
        assertTrue("total was $total", total in 6..8)
        assertEquals(CefrLevel.A1, PlacementTest.estimateLevel(answers, SelfLevel.BEGINNER))
        assertEquals(CefrLevel.A2, PlacementTest.estimateLevel(answers, SelfLevel.SOME))
    }

    @Test
    fun `start level is gentler for B1`() {
        assertEquals(CefrLevel.A1, PlacementTest.startLevelFor(CefrLevel.A1))
        assertEquals(CefrLevel.A2, PlacementTest.startLevelFor(CefrLevel.A2))
        assertEquals(CefrLevel.A2, PlacementTest.startLevelFor(CefrLevel.B1))
    }

    @Test
    fun `result text changes when start level differs from real level`() {
        val same = PlacementTest.resultTextAr(CefrLevel.A2, CefrLevel.A2)
        val gentler = PlacementTest.resultTextAr(CefrLevel.B1, CefrLevel.A2)
        assertTrue(same.contains("A2"))
        assertTrue(gentler.contains("B1") && gentler.contains("A2"))
        assertTrue(same != gentler)
    }
}
