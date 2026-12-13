package com.autota.server.domain.course.repository;

import com.autota.server.domain.course.entity.Course;
import com.autota.server.domain.course.entity.Enrollment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface EnrollmentRepository extends JpaRepository<Enrollment, Long> {
    boolean existsByCourseAndStudentId(Course course, Long studentId);

    @Query("select e.studentId from Enrollment e where e.course.id = :courseId")
    List<Long> findStudentIds(@Param("courseId") Long courseId);
}
