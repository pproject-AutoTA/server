package com.autota.server.domain.submission.service;

import com.autota.server.domain.submission.dto.SuspicionLabel;
import com.autota.server.domain.submission.dto.SuspicionLabel.Code;
import com.autota.server.domain.submission.entity.SubmissionActivity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 과정 기록으로 의심 라벨을 붙인다(PROC-05). 저장하지 않고 조회할 때마다 계산한다.
 * 임계값은 샘플 제출로 정하기 전의 임시값이라 설정(suspicion.*)에서 읽는다. 화면 이탈(AWAY)은 아직 붙이지 않는다.
 */
@Component
public class SuspicionLabeler {
    private final double bulkInsertRatio;
    private final double lowEditRatio;
    private final int tooFastCharsPerMinute;

    public SuspicionLabeler(@Value("${suspicion.bulk-insert-ratio}") double bulkInsertRatio,
                            @Value("${suspicion.low-edit-ratio}") double lowEditRatio,
                            @Value("${suspicion.too-fast-chars-per-minute}") int tooFastCharsPerMinute) {
        this.bulkInsertRatio = bulkInsertRatio;
        this.lowEditRatio = lowEditRatio;
        this.tooFastCharsPerMinute = tooFastCharsPerMinute;
    }

    /** 과정 기록 수집을 켠 과제의 제출 하나에 붙는 라벨. 순서는 명세의 표를 따른다. activity가 없으면 null을 넘긴다. */
    public List<SuspicionLabel> label(String code, SubmissionActivity activity) {
        if (activity == null) {
            return List.of(new SuspicionLabel(Code.NO_LOG, "과정 기록이 없음"));
        }
        int length = code.length();
        List<SuspicionLabel> labels = new ArrayList<>();

        // 브라우저가 줄바꿈(CRLF)을 한 글자로 세었을 수 있어 두 길이 모두와 견준다
        int reported = activity.finalCodeLength();
        if (reported != length && reported != code.replace("\r\n", "\n").length()) {
            labels.add(new SuspicionLabel(Code.NO_LOG,
                    "보고된 코드 길이 %d자가 실제 %d자와 다름".formatted(reported, length)));
        }

        List<String> bulk = new ArrayList<>();
        if (activity.maxInsertChars() >= length * bulkInsertRatio) {
            bulk.add("%d자가 한 번에 입력됨".formatted(activity.maxInsertChars()));
        }
        if (activity.pastedChars() >= length * bulkInsertRatio) {
            bulk.add("%d자가 붙여넣기로 입력됨".formatted(activity.pastedChars()));
        }
        if (!bulk.isEmpty()) {
            labels.add(new SuspicionLabel(Code.BULK_INSERT, "%d자 중 %s".formatted(length, String.join(", ", bulk))));
        }

        // "거의"의 기준: 지운 글자도, 넣은 글자와 코드 길이의 차이도 이 글자 수 이하
        double nearly = length * lowEditRatio;
        if (activity.deletedChars() <= nearly && Math.abs(activity.insertedChars() - length) <= nearly) {
            labels.add(new SuspicionLabel(Code.LOW_EDIT, "%d자를 넣는 동안 지운 글자가 %d자"
                    .formatted(activity.insertedChars(), activity.deletedChars())));
        }

        // 분당 tooFastCharsPerMinute자로 넣었을 때 걸리는 시간보다 짧으면 붙인다
        if (activity.activeMs() < length * 60_000.0 / tooFastCharsPerMinute) {
            labels.add(new SuspicionLabel(Code.TOO_FAST,
                    "%d자를 %d초 동안 입력함".formatted(length, activity.activeMs() / 1000)));
        }
        return labels;
    }
}
