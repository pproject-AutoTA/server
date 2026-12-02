package com.autota.server.domain.course.controller;

import com.autota.server.domain.auth.jwt.AuthUser;
import com.autota.server.domain.course.dto.CourseResponse;
import com.autota.server.domain.course.service.CourseService;
import com.autota.server.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "수업")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/courses")
public class CourseController {
    private final CourseService courseService;

    /** 내 수업 목록. 학생은 참여한 수업, 교수는 개설한 수업이 나온다. */
    @GetMapping("/me")
    public ApiResponse<List<CourseResponse>> getMyCourse(@AuthenticationPrincipal AuthUser authUser) {
        return ApiResponse.ok(courseService.getMyCourse(authUser));
    }
}
