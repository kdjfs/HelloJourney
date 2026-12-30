import type { ReactNode } from 'react'

interface XhsNoteRichTextProps {
  text: string
}

type Block =
  | { type: 'heading'; text: string }
  | { type: 'label'; label: string; value: string }
  | { type: 'list'; items: string[] }
  | { type: 'tags'; items: string[] }
  | { type: 'paragraph'; text: string }

const BULLET = /^[•·▪▫\-–—*✅☑]+\s*/
const NUMBERED_HEADING = /^([0-9]{1,2}[.、．)]|[一二三四五六七八九十]{1,3}、)\s*/
const EMOJI_HEADING = /^[\u{1F000}-\u{1FAFF}\u{2600}-\u{27BF}\u{2B00}-\u{2BFF}]/u
const HASHTAG_ONLY = /^(#[^#\s]{1,24}(\[话题\])?#\s*)+$/
/** 「📍 地址：xxx」「🚇 地铁：xxx」这类带 emoji 前缀的信息行 */
const LABEL = /^([\u{1F000}-\u{1FAFF}\u{2600}-\u{27BF}\u{2B00}-\u{2BFF}]\s*[^：:\n]{0,10})[：:]\s*(.+)$/u

/** 小红书正文里的 #话题[话题]# 统一抽成标签，避免行内一堆方括号。 */
function normalizeHashtag(token: string): string {
  return token.replace(/\[话题\]#?$/g, '').trim()
}

function parseBlocks(text: string): Block[] {
  const lines = text
    .replace(/\r\n?/g, '\n')
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean)

  const blocks: Block[] = []
  let bullets: string[] = []
  const flushBullets = () => {
    if (bullets.length > 0) {
      blocks.push({ type: 'list', items: bullets })
      bullets = []
    }
  }

  for (const line of lines) {
    if (HASHTAG_ONLY.test(line)) {
      flushBullets()
      const tags = (line.match(/#[^#\s]+/g) ?? []).map(normalizeHashtag).filter(Boolean)
      if (tags.length > 0) blocks.push({ type: 'tags', items: tags })
      continue
    }

    if (BULLET.test(line)) {
      bullets.push(line.replace(BULLET, '').trim())
      continue
    }
    flushBullets()

    const labelMatch = LABEL.exec(line)
    if (labelMatch && labelMatch[2].length > 6) {
      blocks.push({ type: 'label', label: labelMatch[1].trim(), value: labelMatch[2].trim() })
      continue
    }

    const looksLikeHeading =
      (EMOJI_HEADING.test(line) && line.length <= 30) ||
      (NUMBERED_HEADING.test(line) && line.length <= 32)
    if (looksLikeHeading) {
      blocks.push({ type: 'heading', text: line.replace(NUMBERED_HEADING, '').trim() })
      continue
    }

    blocks.push({ type: 'paragraph', text: line })
  }
  flushBullets()
  return blocks
}

/** 段落里的 #话题# 高亮成胶囊，其余保持正文。 */
function renderInline(text: string): ReactNode[] {
  const parts = text.split(/(#[^#\s]{1,24}#)/g)
  return parts.map((part, index) => {
    if (/^#[^#\s]+#$/.test(part)) {
      return <span className="xhs-rich-tag" key={`tag-${index}`}>{part.replace(/[#]/g, '')}</span>
    }
    return <span key={`text-${index}`}>{part}</span>
  })
}

/**
 * 小红书正文的富文本排版。
 *
 * 笔记正文是「emoji 小标题 + 项目符号 + 话题标签」混排的纯文本，
 * 直接 pre-wrap 会糊成一整块。这里按行做轻量结构化：
 * 话题标签 → 标签云；•/✅ 开头 → 列表；emoji 短行 / 数字序号 → 小标题；
 * 「📍 地址：xxx」→ 定义行；其余 → 段落。
 */
function XhsNoteRichText({ text }: XhsNoteRichTextProps) {
  if (!text?.trim()) return null
  const blocks = parseBlocks(text)

  return (
    <div className="xhs-rich">
      {blocks.map((block, index) => {
        const key = `${block.type}-${index}`
        switch (block.type) {
          case 'tags':
            return (
              <div className="xhs-rich-tags" key={key}>
                {block.items.map((tag) => <span className="xhs-rich-tag" key={tag}>{tag}</span>)}
              </div>
            )
          case 'heading':
            return <h4 className="xhs-rich-heading" key={key}>{block.text}</h4>
          case 'label':
            return (
              <p className="xhs-rich-label" key={key}>
                <span className="xhs-rich-label__name">{block.label}</span>
                <span className="xhs-rich-label__value">{renderInline(block.value)}</span>
              </p>
            )
          case 'list':
            return (
              <ul className="xhs-rich-list" key={key}>
                {block.items.map((item, i) => <li key={`${key}-${i}`}>{renderInline(item)}</li>)}
              </ul>
            )
          case 'paragraph':
          default:
            return <p className="xhs-rich-paragraph" key={key}>{renderInline(block.text)}</p>
        }
      })}
    </div>
  )
}

export default XhsNoteRichText
