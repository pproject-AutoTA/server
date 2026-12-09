package com.autota.judge.runner;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** docker, kubectl 같은 CLI를 한 번 실행하고 출력을 모은다. 두 실행기가 같이 쓴다. */
final class Cli {

    /** 짧은 명령의 출력 상한. 오류 메시지를 읽는 용도다. */
    static final int SMALL = 4096;

    private Cli() {
    }

    /**
     * @param stdin       표준 입력으로 넘길 내용. 다 쓰면 닫는다. 없으면 바로 닫는다.
     * @param stdoutLimit 표준 출력을 여기까지만 남긴다. 넘으면 {@link Captured#stdoutOverflowed()}가 참이다.
     * @throws IOException      명령을 실행하지 못했다
     * @throws TimeoutException 제한 시간 안에 끝나지 않아 강제로 끝냈다
     */
    static Captured run(List<String> command, byte[] stdin, Duration timeout, int stdoutLimit)
            throws IOException, TimeoutException, InterruptedException {
        Process process = new ProcessBuilder(new ArrayList<>(command)).start();
        Drain stdout = new Drain(process.getInputStream(), stdoutLimit, "cli-stdout");
        Drain stderr = new Drain(process.getErrorStream(), SMALL, "cli-stderr");
        // 따로 쓴다. 상대가 읽지 않고 멈춰 있으면 쓰기가 막히는데, 그때도 아래 제한 시간이 걸려야 한다.
        Thread.ofVirtual().name("cli-stdin").start(() -> {
            try (OutputStream out = process.getOutputStream()) {
                if (stdin != null) {
                    out.write(stdin);
                }
            } catch (IOException e) {
                // 상대가 다 읽기 전에 끝났다. 원인은 호출한 쪽이 종료 상태로 판단한다.
            }
        });
        try {
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                throw new TimeoutException(command.getFirst() + " " + timeout.toSeconds() + "초 초과");
            }
            stdout.join();
            stderr.join();
        } catch (InterruptedException e) {
            process.destroyForcibly();
            throw e;
        }
        return new Captured(process.exitValue(), stdout.text(), stderr.text().strip(), stdout.overflowed());
    }

    record Captured(int exitCode, String stdout, String stderr, boolean stdoutOverflowed) {

        List<String> stdoutLines() {
            return stdout.lines().filter(line -> !line.isBlank()).toList();
        }
    }

    /** 스트림을 끝까지 읽는다. 읽기를 멈추면 상대 프로세스가 쓰다가 막히므로 상한을 넘어도 계속 읽는다. */
    private static final class Drain {

        private final ByteArrayOutputStream kept = new ByteArrayOutputStream();
        private final Thread thread;
        private volatile boolean overflowed;

        Drain(InputStream in, int limit, String threadName) {
            thread = Thread.ofVirtual().name(threadName).start(() -> {
                byte[] buffer = new byte[8192];
                try (in) {
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        int room = limit - kept.size();
                        if (read > room) {
                            overflowed = true;
                        }
                        if (room > 0) {
                            kept.write(buffer, 0, Math.min(read, room));
                        }
                    }
                } catch (IOException e) {
                    // 프로세스를 강제로 끝내면 스트림이 닫힌다. 읽은 데까지만 쓴다.
                }
            });
        }

        void join() throws InterruptedException {
            thread.join();
        }

        boolean overflowed() {
            return overflowed;
        }

        String text() {
            return kept.toString(StandardCharsets.UTF_8);
        }
    }
}
