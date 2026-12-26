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

import type { ReactNode } from 'react'
import { isReplaced, kindLabel, recordNo, stubTarget } from '../recording'
import { shortName } from '../targets'
import type { Comparison, Difference, DifferenceKind, DifferencePlace, RollbackPoint } from '../types'
import { Button } from './Button'
import { SideView } from './RecordCalls'
import { ScriptButton } from './ScriptButton'
import type { ScriptOps } from './ScriptButton'

interface Props {
  comparison: Comparison
  /** いま選んでいる組の結果ではない。済んだ候補を続けて用意しないよう、主なボタンを目立たせない。 */
  stale: boolean
  /** まとめて登録するスタブ。あれば、いちばん上に出し、主なボタンはその中のものにする。 */
  together: ReactNode
  script: ScriptOps
  onPrepare: (className: string, method: string) => void
  onPrepareRollback: (point: RollbackPoint) => void
}

function PrepareButton({ diff, onPrepare }: { diff: Difference; onPrepare: Props['onPrepare'] }) {
  const t = stubTarget(diff.base, diff.target)
  if (!t) return null
  return (
    <Button className="small" onClick={() => onPrepare(t.className, t.method)} aria-label={`スタブを用意: ${shortName(t.className, t.method)}`}>
      スタブを用意
    </Button>
  )
}

/** 基準と同じ結果にそろえれば解決しうる違い。片方だけの呼出し(CALL)は含めない。 */
const ALIGNABLE = new Set<DifferenceKind>(['EXCEPTION', 'PRESENCE', 'TYPE', 'VALUE'])

function PlaceValue({ value }: { value?: string }) {
  return value === undefined ? <span className="muted">なし</span> : <span className="mono wrap">{value}</span>
}

function PlaceItem({ place }: { place: DifferencePlace }) {
  return (
    <li>
      {place.path === '' ? <span className="muted">戻り値</span> : <span className="mono wrap">{place.path}</span>}
      <span>: </span>
      <span className="sr-only">基準 </span>
      <PlaceValue value={place.base} />
      <span aria-hidden="true"> → </span>
      <span className="sr-only">比較先 </span>
      <PlaceValue value={place.target} />
    </li>
  )
}

/** 戻り値の中で、どこの値が違うか。要約の文字列では見分けがつかない違いを補う。 */
function DiffPlaces({ places, more }: { places?: DifferencePlace[]; more?: number }) {
  if (!places || places.length === 0) return null
  return (
    <div className="diff-places">
      <div className="side-title">違うところ</div>
      <ul className="plain" aria-label="違うところ">
        {places.map((p, i) => (
          <PlaceItem key={i} place={p} />
        ))}
      </ul>
      {more ? <p className="hint">ほか {more} か所</p> : null}
    </div>
  )
}

/** まとめて示した、片方だけの呼出しの数。1件ずつなら、上に出ているものがすべて。 */
function OneSidedCalls({ base, target }: { base: number; target: number }) {
  if (base <= 1 && target <= 1) return null
  const counts = [base > 0 && `基準だけの呼出しが ${base} 件`, target > 0 && `比較先だけの呼出しが ${target} 件`].filter(Boolean)
  return <p className="hint">続けて、{counts.join('、')}あります。最初のものだけを示しています。</p>
}

function DiffBody({
  diff,
  onPrepare,
  script,
  baseId,
  targetId,
  scriptKey,
  primary,
}: {
  diff: Difference
  onPrepare: Props['onPrepare']
  script: ScriptOps
  baseId: number
  targetId: number
  scriptKey: string
  primary?: boolean
}) {
  const base = ALIGNABLE.has(diff.kind) ? diff.base : undefined
  // 同じメソッドの呼出しのときだけ、相手の引数と比べて、値の違う引数を条件から外せる。
  const t = diff.target
  const sameMethod = base && t && t.method === base.method && t.className === base.className
  return (
    <>
      <div className="diff-sides">
        <SideView title="基準(1回目)" side={diff.base} />
        <SideView title="比較先(2回目)" side={diff.target} />
      </div>
      <DiffPlaces places={diff.places} more={diff.morePlaces} />
      <OneSidedCalls base={diff.baseOnly ?? 0} target={diff.targetOnly ?? 0} />
      <div className="actions bar">
        {base && (
          <ScriptButton
            ops={script}
            scriptKey={scriptKey}
            id={baseId}
            call={base.index}
            target={sameMethod ? { id: targetId, call: t.index } : undefined}
            label="基準と同じ結果のスタブを用意"
            name={shortName(base.className, base.method)}
            primary={primary}
          />
        )}
        <PrepareButton diff={diff} onPrepare={onPrepare} />
      </div>
    </>
  )
}

function DiffTitle({ diff }: { diff: Difference }) {
  const side = diff.target ?? diff.base
  return (
    <>
      <span className="badge ng">{kindLabel(diff.kind)}</span>{' '}
      {side && <span className="mono wrap">{shortName(side.className, side.method)}</span>}
      {diff.target && isReplaced(diff.target) && <> <span className="badge warn">スタブで差し替え</span></>}
    </>
  )
}

/** 違いがあっても、比較の結果に出ないところ。候補がなければ、原因がここにあるかもしれないので、注意の色にする。 */
function BlindSpots({ uncompared = [], truncated, warn }: Pick<Comparison, 'uncompared' | 'truncated'> & { warn: boolean }) {
  if (uncompared.length === 0 && !truncated) return null
  return (
    <section className={warn ? 'notice warn' : undefined} aria-label="比べられなかったところ">
      <h3>比べられなかったところ</h3>
      {truncated && <p>呼出しが多すぎて、途中から記録していません。その先に違いがあっても、ここには出ません。</p>}
      {uncompared.length > 0 && (
        <>
          <p>次の呼出しは、戻り値の中身を読み取れない部分があり、同じだったとは言えません。</p>
          <ul className="plain">
            {uncompared.map((u) => (
              <li key={u.index}>
                <span className="mono wrap">{shortName(u.className, u.method)}</span> <span className="muted wrap">{u.reason}</span>
              </li>
            ))}
          </ul>
        </>
      )}
    </section>
  )
}

/** 比較の結果。候補を最初に示す。記録した呼出しの外で失敗したときは、候補より先に、取消しのスタブを示す。 */
export function ComparisonView({ comparison, stale, together, script, onPrepare, onPrepareRollback }: Props) {
  const { differences, suggested, outsideCalls, rollbackPoints } = comparison
  const candidate = suggested !== undefined ? differences[suggested] : undefined
  const candidateSection = candidate && (
    <section className={together ? 'candidate secondary' : 'candidate'} aria-label="スタブの候補">
      <h3>スタブの候補</h3>
      {together && <p className="hint">まとめて登録せずに、原因を1つずつ確かめたいときは、こちらから作ります。</p>}
      <p className="candidate-title">
        <DiffTitle diff={candidate} />
      </p>
      {candidate.base && candidate.target?.outcome === 'RETURNED' && isReplaced(candidate.target) && (
        <p className="notice warn">
          比較先の結果は、スタブの値です。基準との違いを確かめてください。記録から作ったスタブなら、写せない項目が足りないためで、作り直しても直りません。
          {rollbackPoints.length > 0 ? 'スクリプトに書き足すか、更新を取り消すスタブを試してください。' : 'スクリプトに書き足してください。'}
        </p>
      )}
      <DiffBody
        diff={candidate}
        onPrepare={onPrepare}
        script={script}
        baseId={comparison.base}
        targetId={comparison.target}
        scriptKey="candidate"
        primary={!outsideCalls && !stale && !together}
      />
      <p className="hint">
        {outsideCalls
          ? '採番や時刻の違いのように、原因ではないことが多くあります。'
          : '最も見込みのある違いです。原因と断定するものではありません。'}
      </p>
      <p className="hint">
        「基準と同じ結果のスタブを用意」は、基準と同じ引数のときに、基準の結果を返すスクリプトを作ります。「スタブを用意」は、対象を選ぶだけです。書きかけのスクリプトがあれば、残します。
      </p>
    </section>
  )
  return (
    <section className="comparison" aria-label="比較の結果">
      <p className="muted">
        基準 <span className="mono">{recordNo(comparison.base)}</span> と比較先 <span className="mono">{recordNo(comparison.target)}</span> を比べました。
        {comparison.argumentsDiffer && '引数の値が違うリクエストどうしです。'}
      </p>

      {together}

      {!outsideCalls && candidateSection}

      {outsideCalls && (
        <section className="notice warn" aria-label="記録した呼出しの外での失敗">
          <strong>記録した呼出しの外で失敗した可能性があります</strong>
          <p>
            ステータスは違いますが、呼出しには、原因になりそうな違いがありません。トランザクションの確定時など、記録した呼出しの外で失敗したと考えられます。
            {rollbackPoints.length > 0
              ? '次の取消しのスタブを試してください。'
              : 'トランザクションを始めたメソッドは、記録した呼出しの中にありません。'}
          </p>
        </section>
      )}

      <BlindSpots uncompared={comparison.uncompared} truncated={comparison.truncated} warn={!candidate} />

      {rollbackPoints.length > 0 && (
        <section className="rollback" aria-label="更新を取り消す場所">
          <h3>更新を取り消す場所</h3>
          <p className="hint">基準の中でトランザクションを始めたメソッドです。ここに更新だけを取り消すスタブを登録すると、同じリクエストを繰り返せます。決済やメールの送信のような、データベースの外への作用は取り消せないので、別に差し替えてください。{rollbackPoints.length > 1 && '候補の呼出しを囲むものを、先に並べています。'}</p>
          <ul className="plain">
            {rollbackPoints.map((p) => (
              <li key={`${p.className}#${p.method}`}>
                <span className="mono wrap">{shortName(p.className, p.method)}</span>{' '}
                <Button
                  className="small"
                  onClick={() => onPrepareRollback(p)}
                  aria-label={`取消しのスタブを用意: ${shortName(p.className, p.method)}`}
                >
                  取消しのスタブを用意
                </Button>
              </li>
            ))}
          </ul>
        </section>
      )}

      {outsideCalls && candidateSection}

      <h3>違いの一覧(終わった順)</h3>
      {differences.length === 0 ? (
        <p className="muted">結果の違いはありません。</p>
      ) : (
        <ol className="diffs" aria-label="違いの一覧">
          {differences.map((d, i) => (
            <li key={i}>
              <div className="diff-title">
                <DiffTitle diff={d} />
                {i === suggested && <span className="badge ok">候補</span>}
              </div>
              <DiffBody diff={d} onPrepare={onPrepare} script={script} baseId={comparison.base} targetId={comparison.target} scriptKey={`diff-${i}`} />
            </li>
          ))}
        </ol>
      )}
    </section>
  )
}
