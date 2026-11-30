'use client';

import { createContext, useContext, type ReactNode } from 'react';

/** Undefined means inline controls; null reserves a Wiki header slot until it mounts. */
export const ContentTranslationControlSlot = createContext<HTMLElement | null | undefined>(undefined);

export type TranslationControlPlacement = 'inline' | 'compact' | 'reader-toolbar';

export const ReaderTranslationContext = createContext<ReactNode>(null);

export function ReaderTranslationControl() {
  return useContext(ReaderTranslationContext);
}
