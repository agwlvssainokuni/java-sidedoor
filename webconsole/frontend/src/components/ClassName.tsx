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

import { Fragment } from 'react'

/** 狭い欄で、単語の途中ではなく、区切りの後で折り返す。 */
function breakAfter(text: string, separator: string) {
  return text.split(separator).map((part, i) => (
    <Fragment key={i}>
      {i > 0 && (
        <>
          {separator}
          <wbr />
        </>
      )}
      {part}
    </Fragment>
  ))
}

/** クラスの完全修飾名。パッケージの区切りで折り返す。 */
export function ClassName({ name }: { name: string }) {
  return breakAfter(name, '.')
}

/** 引数の型を含む、メソッドの短い表記。引数の区切りで折り返す。 */
export function MethodName({ name }: { name: string }) {
  return breakAfter(name, ',')
}
