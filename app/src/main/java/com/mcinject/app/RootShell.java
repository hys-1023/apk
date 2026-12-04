package com.mcinject.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** 以 root（su -c）执行一条命令并等待结果。用于浏览文件、导入/删除资源库内容。 */
final class RootShell {
    private RootShell() {
    }

    static final class Result {
        final int code;
        final byte[] out;

        Result(int code, byte[] out) {
            this.code = code;
            this.out = out;
        }

        String text() {
            return new String(out, StandardCharsets.UTF_8);
        }
    }

    /** 给 shell 用的单引号转义。 */
    static String q(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** 执行命令，返回标准输出（stderr 丢弃）。无法执行 su 时 code=-1。 */
    static Result run(String cmd) {
        try {
            ProcessBuilder pb = new ProcessBuilder("su", "-c", cmd);
            Process p = pb.start();
            final InputStream err = p.getErrorStream();
            Thread drain = new Thread(new Runnable() {
                @Override
                public void run() {
                    byte[] b = new byte[1024];
                    try {
                        while (err.read(b) > 0) {
                            // 丢弃，避免缓冲区写满卡住
                        }
                    } catch (IOException ignored) {
                        // 进程结束
                    }
                }
            });
            drain.setDaemon(true);
            drain.start();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            InputStream in = p.getInputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
            int code = p.waitFor();
            return new Result(code, bo.toByteArray());
        } catch (IOException e) {
            return new Result(-1, new byte[0]);
        } catch (InterruptedException e) {
            return new Result(-1, new byte[0]);
        }
    }
}
