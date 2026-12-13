/**
 * 纯浏览器端 PDF 文本提取器（按需懒加载 pdfjs-dist legacy 构建，兼容 es2020）。
 * 仅在用户主动选择 PDF 文件时才动态加载 pdf.mjs 与 worker，不进入首屏包。
 */

export const MAX_PDF_BYTES = 10 * 1024 * 1024;
export const MAX_PDF_PAGES = 15;
export const MIN_VALID_CHARS = 20;
export const MAX_EXTRACT_CHARS = 4000;

export interface PdfExtractResult {
  text: string;
  pageCount: number;
  processedPages: number;
  totalChars: number;
  truncated: boolean;
}

const LINE_BREAK_Y_THRESHOLD = 4;
const LATIN_END_RE = /[A-Za-z0-9\u00C0-\u024F]$/;
const LATIN_START_RE = /^[A-Za-z0-9\u00C0-\u024F]/;

export async function extractTextFromPdf(file: File): Promise<PdfExtractResult> {
  const isPdf =
    file.type === 'application/pdf' || file.name.toLowerCase().endsWith('.pdf');
  if (!isPdf) {
    throw new Error('仅支持上传 PDF 格式文件（.pdf）');
  }
  if (file.size <= 0) {
    throw new Error('所选 PDF 文件为空，请重新选择');
  }
  if (file.size > MAX_PDF_BYTES) {
    const limitMb = Math.round(MAX_PDF_BYTES / (1024 * 1024));
    throw new Error(`PDF 文件过大，请上传不超过 ${limitMb} MB 的文件`);
  }

  const [pdfjsLib, workerMod] = await Promise.all([
    import('pdfjs-dist/legacy/build/pdf.mjs'),
    import('pdfjs-dist/legacy/build/pdf.worker.min.mjs?url'),
  ]);
  if (pdfjsLib.GlobalWorkerOptions && workerMod.default) {
    pdfjsLib.GlobalWorkerOptions.workerSrc = workerMod.default;
  }

  const data = new Uint8Array(await file.arrayBuffer());
  const loadingTask = pdfjsLib.getDocument({ data, useSystemFonts: true });
  const pageTexts: string[] = [];
  let pageCount = 0;
  let processedPages = 0;

  try {
    const doc = await loadingTask.promise.catch((err: unknown) => {
      const name =
        err && typeof err === 'object' && 'name' in err
          ? String((err as { name: unknown }).name)
          : '';
      if (name === 'PasswordException') {
        throw new Error('该 PDF 受密码保护，请先解除加密后再上传，或直接复制文字粘贴');
      }
      throw new Error('PDF 文件解析失败，请确认文件未损坏，或直接复制文字粘贴');
    });

    pageCount = doc.numPages;
    processedPages = Math.min(pageCount, MAX_PDF_PAGES);

    for (let pageNum = 1; pageNum <= processedPages; pageNum++) {
      const page = await doc.getPage(pageNum);
      try {
        const content = await page.getTextContent();
        let pageBuf = '';
        let lastY: number | null = null;

        for (const item of content.items) {
          if (!('str' in item)) continue;
          const str = item.str;
          const rawY =
            Array.isArray(item.transform) && item.transform.length > 5
              ? Number(item.transform[5])
              : null;
          const y = rawY !== null && Number.isFinite(rawY) ? rawY : null;

          if (str.length > 0) {
            if (
              lastY !== null &&
              y !== null &&
              Math.abs(y - lastY) > LINE_BREAK_Y_THRESHOLD
            ) {
              if (pageBuf.length > 0 && !pageBuf.endsWith('\n')) {
                pageBuf += '\n';
              }
            } else if (
              pageBuf.length > 0 &&
              !pageBuf.endsWith('\n') &&
              LATIN_END_RE.test(pageBuf) &&
              LATIN_START_RE.test(str)
            ) {
              pageBuf += ' ';
            }

            pageBuf += str;
            if (y !== null) {
              lastY = y;
            }
          }

          if (item.hasEOL && pageBuf.length > 0 && !pageBuf.endsWith('\n')) {
            pageBuf += '\n';
          }
        }

        const trimmedPage = pageBuf.trim();
        if (trimmedPage) {
          pageTexts.push(trimmedPage);
        }
      } finally {
        page.cleanup();
      }
    }
  } finally {
    await loadingTask.destroy().catch(() => undefined);
  }

  const cleaned = pageTexts
    .join('\n\n')
    .replace(/\r\n?/g, '\n')
    .replace(/[ \t]+\n/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim();

  if (cleaned.replace(/\s+/g, '').length < MIN_VALID_CHARS) {
    throw new Error('该 PDF 未提取到足够文字，可能为扫描图片版，请直接复制文字粘贴');
  }

  const totalChars = cleaned.length;
  const truncated = totalChars > MAX_EXTRACT_CHARS;

  return {
    text: truncated ? cleaned.slice(0, MAX_EXTRACT_CHARS) : cleaned,
    pageCount,
    processedPages,
    totalChars,
    truncated,
  };
}
