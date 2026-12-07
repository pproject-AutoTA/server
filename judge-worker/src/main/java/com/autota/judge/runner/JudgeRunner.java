package com.autota.judge.runner;

import com.autota.judge.message.JudgeRequest;

/**
 * 채점 컨테이너를 한 번 띄워 끝날 때까지 기다린다(ADR 0006).
 * 로컬은 DockerRunner, 운영은 KubernetesRunner가 구현한다. 격리 옵션은 구현이 건다.
 */
public interface JudgeRunner {

    /**
     * @param request     파싱한 요청. 자원 상한과 케이스 수를 읽는 데 쓴다.
     * @param requestJson 받은 메시지 본문. 컨테이너의 표준 입력으로 그대로 넘긴다.
     * @return 컨테이너의 종료 상태와 표준 출력. 학생 코드가 실패해도 예외가 아니다.
     * @throws RunnerException 컨테이너를 띄우지 못했거나 끝까지 기다리지 못했을 때
     */
    RunOutput run(JudgeRequest request, byte[] requestJson) throws RunnerException;
}
