package com.autota.judge.runner;

import java.util.List;

/**
 * 채점 컨테이너 한 번의 실행 결과.
 *
 * @param exitCode    컨테이너 종료 코드. 뜻은 judge-image/README.md의 표를 따른다.
 * @param oomKilled   컨테이너가 메모리 상한에 걸려 죽었는지
 * @param stdoutLines 표준 출력의 줄들. 한 줄이 케이스 하나의 결과(JSON)다.
 * @param stderr      표준 에러 끝부분. 실행 스크립트 자신의 오류만 나온다.
 */
public record RunOutput(int exitCode, boolean oomKilled, List<String> stdoutLines, String stderr) {
}
