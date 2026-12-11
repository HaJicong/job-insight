/**
 * 问数助手的 SQL 小工具：轻量分词（关键字高亮）与按子句换行的展示排版。
 * 只用于展示，复制时仍用后端返回的原始 SQL。
 */

export type SqlTokenKind = 'keyword' | 'func' | 'view' | 'string' | 'number' | 'ident' | 'comment' | 'punct' | 'space' | 'plain';

export interface SqlToken {
  text: string;
  kind: SqlTokenKind;
}

const keywords = new Set(
  `SELECT FROM WHERE GROUP BY ORDER HAVING LIMIT OFFSET AS AND OR NOT IN IS NULL LIKE BETWEEN CASE WHEN THEN ELSE END
   DISTINCT ON JOIN LEFT RIGHT INNER OUTER CROSS UNION ALL DESC ASC INTO OUTFILE DUMPFILE DROP TABLE DELETE UPDATE INSERT
   VALUES SET CREATE ALTER TRUNCATE EXISTS WITH GRANT REVOKE SHOW USE LOAD DATA INFILE REPLACE CALL EXEC STATEMENT FOR`.split(/\s+/),
);

const functions = new Set(
  'COUNT SUM AVG MIN MAX ROUND IF IFNULL COALESCE CONCAT CONCAT_WS DATE_FORMAT SUBSTRING SUBSTR CAST LENGTH CHAR_LENGTH UPPER LOWER ABS FLOOR CEIL NULLIF GREATEST LEAST YEAR MONTH SLEEP BENCHMARK'.split(
    ' ',
  ),
);

/** 语义层 4 个视图（契约 §2.6 白名单） */
export const semanticViews = ['v_q_job', 'v_q_job_skill', 'v_q_city_stats', 'v_q_skill_stats'] as const;
const viewSet = new Set<string>(semanticViews);

const tokenRe = /(--[^\n]*|#[^\n]*|\/\*[\s\S]*?\*\/)|('(?:[^'\\]|\\.|'')*'?)|(`[^`]*`?)|(\b\d+(?:\.\d+)?\b)|([A-Za-z_][A-Za-z0-9_.]*)|(\s+)|([(),;*=<>!+\-/%]+)|([^\s])/g;

export function tokenizeSql(sql: string): SqlToken[] {
  const out: SqlToken[] = [];
  let m: RegExpExecArray | null;
  tokenRe.lastIndex = 0;
  while ((m = tokenRe.exec(sql))) {
    const [text, comment, str, ident, num, word, space, punct] = m;
    if (comment) out.push({ text, kind: 'comment' });
    else if (str) out.push({ text, kind: 'string' });
    else if (ident) out.push({ text, kind: 'ident' });
    else if (num) out.push({ text, kind: 'number' });
    else if (word) {
      const up = word.toUpperCase();
      const next = sql.slice(tokenRe.lastIndex).trimStart();
      if (keywords.has(up)) out.push({ text, kind: 'keyword' });
      else if (functions.has(up) && next.startsWith('(')) out.push({ text, kind: 'func' });
      else if (viewSet.has(word.toLowerCase())) out.push({ text, kind: 'view' });
      else out.push({ text, kind: 'plain' });
    } else if (space) out.push({ text, kind: 'space' });
    else if (punct) out.push({ text, kind: 'punct' });
    else out.push({ text, kind: 'plain' });
  }
  return out;
}

/** 顶层子句前换行（括号内的子查询保持原样），便于在回答卡里阅读 */
const clauseStart = new Set(['FROM', 'WHERE', 'GROUP', 'ORDER', 'HAVING', 'LIMIT', 'UNION', 'JOIN', 'LEFT', 'RIGHT', 'INNER']);

export function formatSqlTokens(sql: string): SqlToken[] {
  const tokens = tokenizeSql(sql.trim());
  const out: SqlToken[] = [];
  let depth = 0;
  tokens.forEach((t, i) => {
    if (t.kind === 'punct') depth += (t.text.match(/\(/g)?.length ?? 0) - (t.text.match(/\)/g)?.length ?? 0);
    if (t.kind === 'keyword' && depth === 0 && i > 0 && clauseStart.has(t.text.toUpperCase())) {
      const prev = out[out.length - 1];
      const prevWord = out.slice(0, -1).reverse().find((x) => x.kind !== 'space');
      // LEFT JOIN、INNER JOIN 之类只在第一个词前换行
      const afterJoinWord = prevWord && ['LEFT', 'RIGHT', 'INNER'].includes(prevWord.text.toUpperCase());
      if (prev?.kind === 'space' && !afterJoinWord) out[out.length - 1] = { text: '\n', kind: 'space' };
    }
    out.push(t);
  });
  return out;
}
