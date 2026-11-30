import type { ComponentPropsWithoutRef } from 'react';
import styles from './page.module.css';

export function PageMain({ children, className, ...props }: ComponentPropsWithoutRef<'main'>) {
  return (
    <main
      {...props}
      id="main-content"
      className={['page', styles.page, className].filter(Boolean).join(' ')}
      tabIndex={-1}
    >
      {children}
    </main>
  );
}
