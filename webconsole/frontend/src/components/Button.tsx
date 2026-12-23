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

import type { ButtonHTMLAttributes } from 'react'

/**
 * 無効の間も disabled にせず aria-disabled とする。disabled にするとフォーカスが body へ移り、
 * キーボード操作が途切れるため。無効の間のクリックは受け付けない(二重送信の防止は保つ)。
 */
export function Button({
  disabled,
  onClick,
  ...rest
}: ButtonHTMLAttributes<HTMLButtonElement> & { disabled?: boolean }) {
  return (
    <button
      type="button"
      {...rest}
      aria-disabled={disabled ? 'true' : 'false'}
      onClick={(e) => {
        if (!disabled) onClick?.(e)
      }}
    />
  )
}
