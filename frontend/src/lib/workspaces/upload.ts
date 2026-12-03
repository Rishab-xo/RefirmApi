import { MAX_UPLOAD_BYTES } from './api';

const PDF_TYPES = new Set(['application/pdf']);

/**
 * Validates a file before upload. The server enforces its own limits; this
 * gives users an immediate, clear message instead of a failed request.
 */
export function validatePdfUpload(file: File): string | null {
  const isPdf = PDF_TYPES.has(file.type) || file.name.toLowerCase().endsWith('.pdf');
  if (!isPdf) return 'Only PDF files can be uploaded.';
  if (file.size === 0) return 'This file is empty.';
  if (file.size > MAX_UPLOAD_BYTES) {
    return `This file is larger than ${MAX_UPLOAD_BYTES / (1024 * 1024)} MB.`;
  }
  return null;
}

export const PDF_ACCEPT = 'application/pdf,.pdf';
