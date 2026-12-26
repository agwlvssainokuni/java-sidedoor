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

import { useState } from 'react'
import { foldMessage } from '../recording'
import { Button } from './Button'

function Folding({ message }: { message: string }) {
  const [expanded, setExpanded] = useState(false)
  const folded = foldMessage(message)
  return (
    <>
      <span className="exception-message">{`: ${folded === null || expanded ? message : folded}`}</span>
      {folded !== null && (
        <Button
          className="small exception-toggle"
          aria-expanded={expanded}
          aria-label={expanded ? '例外の先頭だけを表示' : '例外の全文を表示'}
          onClick={() => setExpanded((v) => !v)}
        >
          {expanded ? '先頭だけを表示' : '全文を表示'}
        </Button>
      )}
    </>
  )
}

/**
 * 例外のメッセージ。長いときは先頭だけを示し、ボタンで全文と切り替える。
 * メッセージが変わったら畳んだ状態から始め、同じ内容のままなら開閉を保つ(key で状態を分ける)。
 */
export function ExceptionMessage({ message }: { message?: string }) {
  if (!message) return null
  return <Folding key={message} message={message} />
}
