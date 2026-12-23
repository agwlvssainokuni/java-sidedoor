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
