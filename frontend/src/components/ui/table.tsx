import { useMemo, useState, type ReactNode } from 'react';
import { ArrowDown, ArrowUp, ArrowUpDown } from 'lucide-react';
import { cn } from './core';

export interface Column<T> {
  key: string;
  header: string;
  cell: (row: T) => ReactNode;
  sortValue?: (row: T) => string | number;
  align?: 'left' | 'right';
  className?: string;
  /** Hidden below the md breakpoint when no mobile card renderer is provided. */
  hideBelow?: 'md' | 'lg';
}

/**
 * Sortable table. On small screens rows render through `mobileRow` as stacked cards so data
 * never requires horizontal scrolling on phones.
 */
export function DataTable<T>({
  rows,
  columns,
  rowKey,
  caption,
  empty,
  mobileRow,
  initialSort,
}: {
  rows: T[];
  columns: Column<T>[];
  rowKey: (row: T) => string;
  caption: string;
  empty?: ReactNode;
  mobileRow?: (row: T) => ReactNode;
  initialSort?: { key: string; dir: 'asc' | 'desc' };
}) {
  const [sort, setSort] = useState(initialSort);
  const sorted = useMemo(() => {
    if (!sort) return rows;
    const col = columns.find((c) => c.key === sort.key);
    if (!col?.sortValue) return rows;
    const dir = sort.dir === 'asc' ? 1 : -1;
    return [...rows].sort((a, b) => {
      const va = col.sortValue!(a);
      const vb = col.sortValue!(b);
      return (typeof va === 'number' && typeof vb === 'number' ? va - vb : String(va).localeCompare(String(vb))) * dir;
    });
  }, [rows, columns, sort]);

  if (!rows.length && empty) return <>{empty}</>;

  const toggle = (key: string) =>
    setSort((s) => (s?.key === key ? (s.dir === 'asc' ? { key, dir: 'desc' } : undefined) : { key, dir: 'asc' }));

  return (
    <>
      {mobileRow && (
        <ul className="divide-y divide-line md:hidden" aria-label={caption}>
          {sorted.map((row) => (
            <li key={rowKey(row)} className="px-4 py-3">
              {mobileRow(row)}
            </li>
          ))}
        </ul>
      )}
      <div className={cn('overflow-x-auto', mobileRow && 'hidden md:block')}>
        <table className="w-full border-collapse text-sm">
          <caption className="sr-only">{caption}</caption>
          <thead>
            <tr className="border-y border-line bg-sunken/70">
              {columns.map((c) => {
                const active = sort?.key === c.key;
                const Icon = active ? (sort!.dir === 'asc' ? ArrowUp : ArrowDown) : ArrowUpDown;
                return (
                  <th
                    key={c.key}
                    scope="col"
                    aria-sort={active ? (sort!.dir === 'asc' ? 'ascending' : 'descending') : undefined}
                    className={cn(
                      'px-4 py-2 text-2xs font-semibold tracking-wider whitespace-nowrap text-ink-3 uppercase',
                      c.align === 'right' ? 'text-right' : 'text-left',
                      c.hideBelow === 'md' && 'hidden md:table-cell',
                      c.hideBelow === 'lg' && 'hidden lg:table-cell',
                    )}
                  >
                    {c.sortValue ? (
                      <button
                        type="button"
                        onClick={() => toggle(c.key)}
                        className={cn('inline-flex items-center gap-1 uppercase hover:text-ink', active && 'text-ink')}
                      >
                        {c.header}
                        <Icon className={cn('size-3', !active && 'opacity-40')} aria-hidden />
                      </button>
                    ) : (
                      c.header
                    )}
                  </th>
                );
              })}
            </tr>
          </thead>
          <tbody className="divide-y divide-line">
            {sorted.map((row) => (
              <tr key={rowKey(row)} className="transition-colors hover:bg-sunken/50">
                {columns.map((c) => (
                  <td
                    key={c.key}
                    className={cn(
                      'px-4 py-3 align-middle text-ink-2',
                      c.align === 'right' && 'text-right tabular-nums',
                      c.hideBelow === 'md' && 'hidden md:table-cell',
                      c.hideBelow === 'lg' && 'hidden lg:table-cell',
                      c.className,
                    )}
                  >
                    {c.cell(row)}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  );
}
