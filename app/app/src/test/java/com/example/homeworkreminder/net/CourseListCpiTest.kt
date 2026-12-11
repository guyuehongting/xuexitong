package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.Course
import org.junit.Assert.assertEquals
import org.junit.Test

class CourseListCpiTest {
    @Test fun findsFirstValidCpiAcrossLinksIncludingEncodedQueries() {
        val courses = parseCourseList("""
            <ul>
              <li courseid="1" clazzid="2">
                <a href="/cover?cpid=10"></a><a href="/bad?cpi=12abc"></a>
                <a href="/launch%3fx=1%26cpi%3d34%26other=1"></a><a href="/later?cpi=56"></a>
              </li>
              <li courseid="3" clazzid="4"><a href="/launch?cpi=78&amp;other=1"></a></li>
              <li courseid="5" clazzid="6"><a href="/launch%3Fcpi%3D90"></a></li>
            </ul>
        """.trimIndent())
        assertEquals(listOf("34", "78", "90"), courses.map { it.cpi })
    }

    @Test fun fillsMissingCpiWithoutReplacingFirstCourseFieldsOrOrder() {
        val courses = parseCourseList("""
            <ul>
              <li courseid="1" clazzid="2"><span class="courseName">首条</span></li>
              <li courseid="1" clazzid="3" cpi="30"><a href="/launch?cpi=99"></a></li>
              <li courseid="1" clazzid="2" cpi="20"><span class="courseName">后条</span></li>
              <li courseid="1" clazzid="2" cpi="21"></li>
            </ul>
        """.trimIndent())
        assertEquals(listOf(Course("1", "2", "首条", "20"), Course("1", "3", "", "30")), courses)
    }
}
