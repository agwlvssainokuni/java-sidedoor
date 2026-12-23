/*
 * Copyright 2026 agwlvssainokuni
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package cherry.sidedoor.integration;

import java.io.IOException;

/** 対象アプリを実プロセスで動かすときの入り口。標準入力が閉じたら終わる。 */
public final class ProcessMain {

    /** 対象アプリの main を持つクラスの名前。 */
    static final String MAIN_CLASS = "integration.main-class";

    private ProcessMain() {
    }

    public static void main(String[] args) throws ReflectiveOperationException {
        // DevTools は、再起動のたびに再起動用のクラスローダーで main を呼び直す。監視は最初の1度だけ始める。
        if (ProcessMain.class.getClassLoader().equals(ClassLoader.getSystemClassLoader())) {
            Thread.ofPlatform().daemon().name("stdin-watcher").start(ProcessMain::exitOnStdinClosed);
        }
        Class.forName(System.getProperty(MAIN_CLASS)).getMethod("main", String[].class).invoke(null, (Object) args);
    }

    /** テストのプロセスがどのように終わっても、また Windows でも、正常な終了の手順で止まるようにする。 */
    private static void exitOnStdinClosed() {
        try {
            while (System.in.read() >= 0) {
                // 何も送られてこないので、閉じるまで待つだけ。
            }
        } catch (IOException e) {
            // 閉じたものとみなす。
        }
        System.exit(0);
    }
}
