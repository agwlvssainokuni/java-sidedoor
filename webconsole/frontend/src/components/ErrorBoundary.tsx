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

import { Component, type ReactNode } from 'react'

/**
 * 描けなかったときの受け皿。これがないと、画面が真っ白になる。
 *
 * core と Web コンソールは同じ版で使う前提なので、応答の形が違う場合の備えは、画面ごとには持たず、ここで1度だけ示す。
 */
export class ErrorBoundary extends Component<{ children: ReactNode }, { error: unknown }> {
  state = { error: undefined }

  static getDerivedStateFromError(error: unknown) {
    return { error }
  }

  render() {
    const { error } = this.state
    if (error === undefined) return this.props.children
    return (
      <div className="app">
        <div className="notice error" role="alert">
          <strong>画面を表示できません</strong>
          <p>
            対象アプリの core と Web コンソールの版が合っていないと、起こることがあります。同じ版にそろえてから、ページを再読込みしてください。
          </p>
          <pre className="mono snippet">{String(error)}</pre>
        </div>
      </div>
    )
  }
}
