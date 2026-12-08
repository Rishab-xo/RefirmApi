'use client';
import { useCallback, useState } from 'react';
import { useAuth } from '@clerk/nextjs';
import Link from 'next/link';
import {
  ChevronLeft,
  ChevronRight,
  Plus,
  RotateCcw,
  Landmark,
  ArrowUpRight,
  CalendarDays,
} from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogCard, DialogHeader, DialogBody, DialogFooter } from '@/components/ui/Dialog';
import { useAsyncResource } from '@/hooks/useAsyncResource';
import { apiPath, getErrorMessage, useApiClient } from '@/lib/api';
import type { WorkspaceSummaryItem as Matter } from '@/lib/workspaces/types';
import { workspaceHref } from '@/lib/workspaces/view';
import { useToast } from '@/components/ui/Toast';
import { ProceedingForm } from './ProceedingForm';
import { HearingForm } from './HearingForm';
import {
  dayInIndia,
  dayLabel,
  shiftDay,
  emptyCase,
  listingNames,
  deadlineNames,
  type TrackedCase,
} from './tracking';
import s from './HearingDiary.module.css';

type Props = {
  matters: Matter[];
  workspaceId: string | null;
  loading: boolean;
  error: string | null;
  reload: () => void;
  onCreate: () => void;
  onShowAll: () => void;
};
type Order = { workspaceId: string; documentId: string; fileName: string; createdAt: string };
type Row = {
  id: string;
  workspaceId: string | null;
  details: TrackedCase['details'];
  record?: TrackedCase;
};
const views = ['Court diary', 'Tracked cases', 'Court updates'] as const;
export function HearingDiary(props: Props) {
  const { userId, isLoaded } = useAuth();
  return (
    <Diary key={userId ?? 'guest'} {...props} authenticated={!!userId} authLoading={!isLoaded} />
  );
}
function Diary({
  matters,
  workspaceId,
  loading,
  error,
  reload,
  onShowAll,
  authenticated,
  authLoading,
}: Props & { authenticated: boolean; authLoading: boolean }) {
  const client = useApiClient(),
    toast = useToast(),
    today = dayInIndia(new Date());
  const fetchCases = useCallback(
    (signal: AbortSignal) => client.get<TrackedCase[]>('/case-tracking', { signal }),
    [client],
  );
  const fetchOrders = useCallback(
    (signal: AbortSignal) => client.get<Order[]>('/case-tracking/orders', { signal }),
    [client],
  );
  const cases = useAsyncResource(authenticated ? fetchCases : null),
    orders = useAsyncResource(authenticated ? fetchOrders : null);
  const [cache, setCache] = useState<TrackedCase[]>(),
    [lastRead, setLastRead] = useState('');
  if (cases.data && cases.data !== cache) {
    setCache(cases.data);
    setLastRead(new Date().toISOString());
  }
  const [view, setView] = useState<(typeof views)[number]>('Court diary'),
    [date, setDate] = useState(today),
    [court, setCourt] = useState(''),
    [term, setTerm] = useState(''),
    [sort, setSort] = useState('date');
  const [open, setOpen] = useState<string | null>(null),
    [form, setForm] = useState<'edit' | 'deadline' | 'create' | null>(null),
    [legacy, setLegacy] = useState<string | null>(null);
  const tracked = (cases.data ?? cache ?? []).filter(
    (r) => !workspaceId || workspaceId === r.workspaceId,
  );
  const inherited: Row[] = matters
    .filter(
      (m) =>
        (!workspaceId || m.workspaceId === workspaceId) &&
        !!(m.nextHearingDate || m.caseNumber || m.cnrNumber || m.courtName || m.litigationStage),
    )
    .map((m) => ({
      id: m.workspaceId,
      workspaceId: m.workspaceId,
      details: {
        ...emptyCase,
        title: m.title || 'Untitled matter',
        courtName: m.courtName || '',
        caseNumber: m.caseNumber || '',
        cnrNumber: m.cnrNumber || '',
        stage: m.litigationStage || '',
        nextHearingDate: m.nextHearingDate ?? null,
      },
    }));
  const rows: Row[] = [
    ...tracked.map((record) => ({
      id: record.id,
      workspaceId: record.workspaceId,
      details: record.details,
      record,
    })),
    ...inherited,
  ];
  const active = rows.find((r) => r.id === open);
  const incomplete =
    !!error || !!cases.error || loading || cases.loading || authLoading || !authenticated;
  const start = shiftDay(date, -((new Date(date + 'T12:00:00Z').getUTCDay() + 6) % 7)),
    week = Array.from({ length: 7 }, (_, i) => shiftDay(start, i));
  const filterText = term.trim().toLowerCase();
  const filtered = rows.filter(
    ({ details: d, workspaceId: id }) =>
      (!court || d.courtName === court) &&
      [
        d.title,
        d.cnrNumber,
        d.caseNumber,
        d.advocate,
        d.courtName,
        matters.find((m) => m.workspaceId === id)?.clientName,
      ].some((v) => v?.toLowerCase().includes(filterText)),
  );
  const agenda = filtered.filter((r) => r.details.nextHearingDate === date);
  const hearings = [...agenda].sort(
    (a, b) =>
      a.details.courtName.localeCompare(b.details.courtName) ||
      a.details.hall.localeCompare(b.details.hall, undefined, { numeric: true }) ||
      a.details.listing.localeCompare(b.details.listing) ||
      a.details.item.localeCompare(b.details.item, undefined, { numeric: true }),
  );
  const courts = [...new Set(rows.map((r) => r.details.courtName).filter(Boolean))].sort();
  const attention = rows
    .filter(
      (r) =>
        !r.details.nextHearingDate ||
        r.details.nextHearingDate < today ||
        (r.details.nextHearingDate === today && r.details.listing === 'UNVERIFIED'),
    )
    .sort(
      (a, b) =>
        Number(b.details.nextHearingDate === today) - Number(a.details.nextHearingDate === today),
    );
  const [allAttention, setAllAttention] = useState(false),
    [allDue, setAllDue] = useState(false);
  const due = tracked
    .flatMap((record) => record.deadlines.filter((d) => !d.done).map((d) => ({ ...d, record })))
    .sort((a, b) => a.due.localeCompare(b.due));
  const updates = [
    ...tracked.flatMap((r) =>
      r.history.map((h, i) => ({
        key: r.id + i,
        at: h.at,
        title: r.details.title,
        description: h.description,
        detail:
          h.description === 'Hearing date changed'
            ? (h.previousDate ?? 'No date') + ' → ' + (h.nextDate ?? 'No date')
            : h.source,
        id: r.id,
        href: '',
      })),
    ),
    ...(orders.data ?? [])
      .filter((o) => !workspaceId || o.workspaceId === workspaceId)
      .map((o) => ({
        key: o.documentId,
        at: o.createdAt,
        title: o.fileName,
        description: 'Order uploaded to matter',
        detail: matters.find((m) => m.workspaceId === o.workspaceId)?.title,
        id: '',
        href: workspaceHref(o.workspaceId, 'review', { documentId: o.documentId }),
      })),
  ].sort((a, b) => b.at.localeCompare(a.at));
  const register = [...filtered].sort((a, b) =>
    sort === 'title'
      ? a.details.title.localeCompare(b.details.title)
      : (a.details.nextHearingDate || '9999').localeCompare(b.details.nextHearingDate || '9999'),
  );
  function refresh() {
    reload();
    cases.reload();
    orders.reload();
  }
  function saved() {
    setForm(null);
    setLegacy(null);
    refresh();
    toast('Record saved');
  }
  async function complete(record: TrackedCase, id: string) {
    try {
      await client.put(apiPath`/case-tracking/${record.id}/deadlines/${id}`, { done: true });
      cases.reload();
      toast('Deadline completed');
    } catch (e) {
      toast(getErrorMessage(e));
    }
  }
  const next = filtered
    .map((r) => r.details.nextHearingDate)
    .filter((d): d is string => !!d && d > date)
    .sort()[0];
  const empty = incomplete
    ? 'The record list is incomplete.'
    : term || court
      ? 'No records match these filters.'
      : view === 'Court diary'
        ? 'No hearing recorded for this day.'
        : 'No tracked cases yet.';
  return (
    <div className={s.scroll}>
      <div className={s.page}>
        <header className={s.header}>
          <div>
            <p className={s.dateline}>
              {dayLabel(today, { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' })}
            </p>
            <h1>Case Tracking</h1>
            <p>
              {workspaceId
                ? matters.find((m) => m.workspaceId === workspaceId)?.title || 'Selected matter'
                : 'Hearings, court records and filing obligations'}
            </p>
          </div>
          <div className={s.actions}>
            {workspaceId && (
              <Button variant="secondary" onClick={onShowAll}>
                All matters
              </Button>
            )}
            <Button
              variant="secondary"
              onClick={refresh}
              disabled={!authenticated || cases.loading}
            >
              <RotateCcw size={14} />
              Refresh records
            </Button>
            <Button
              variant="accent"
              disabled={!authenticated}
              onClick={() => {
                setOpen(null);
                setForm('create');
              }}
            >
              <Plus size={16} />
              Track case
            </Button>
          </div>
        </header>
        <nav className={s.tabs} aria-label="Tracking views">
          {views.map((v) => (
            <button key={v} aria-pressed={view === v} onClick={() => setView(v)}>
              {v}
            </button>
          ))}
        </nav>
        <div className={s.provenance}>
          <span>
            {!authenticated && !authLoading
              ? 'Sign in to view your diary.'
              : 'Source: saved matter records and advocate-entered listings.'}
            {lastRead &&
              ' · Last loaded ' +
                new Date(lastRead).toLocaleTimeString('en-IN', {
                  hour: '2-digit',
                  minute: '2-digit',
                  timeZone: 'Asia/Kolkata',
                }) +
                ' IST'}
          </span>
          <a
            href="https://services.ecourts.gov.in/ecourtindia_v6/"
            target="_blank"
            rel="noreferrer"
          >
            Check eCourts ↗
          </a>
        </div>
        {(error || cases.error) && (
          <div role="alert" className={s.notice}>
            {[
              error && 'Matter records unavailable.',
              cases.error &&
                (cache
                  ? 'Showing previously loaded proceedings.'
                  : 'Tracked proceedings unavailable.'),
            ]
              .filter(Boolean)
              .join(' ')}{' '}
            <button onClick={refresh}>Retry</button>
          </div>
        )}
        <div className={s.layout}>
          <section className={s.register}>
            <div className={s.tools}>
              <div>
                <h2>{view}</h2>
                {view === 'Court diary' && (
                  <small>
                    {dayLabel(start)} –{' '}
                    {dayLabel(shiftDay(start, 6), {
                      day: 'numeric',
                      month: 'long',
                      year: 'numeric',
                    })}
                  </small>
                )}
              </div>
              {view === 'Court diary' && (
                <div className={s.controls}>
                  <button aria-label="Previous week" onClick={() => setDate(shiftDay(date, -7))}>
                    <ChevronLeft size={15} />
                  </button>
                  <button onClick={() => setDate(today)}>Today</button>
                  <button aria-label="Next week" onClick={() => setDate(shiftDay(date, 7))}>
                    <ChevronRight size={15} />
                  </button>
                </div>
              )}
            </div>
            {view === 'Court diary' && (
              <div className={s.week}>
                {week.map((day) => {
                  const n = rows.filter((r) => r.details.nextHearingDate === day).length;
                  return (
                    <button
                      key={day}
                      aria-label={dayLabel(day, { dateStyle: 'full' })}
                      aria-pressed={date === day}
                      onClick={() => setDate(day)}
                    >
                      <small>{dayLabel(day, { weekday: 'short' })}</small>
                      <b>{Number(day.slice(8))}</b>
                      <small>
                        {n ? n + (n === 1 ? ' case' : ' cases') : incomplete ? '…' : '—'}
                      </small>
                    </button>
                  );
                })}
              </div>
            )}
            {view !== 'Court updates' && (
              <div className={s.filters}>
                <input
                  type="search"
                  aria-label="Search cases"
                  placeholder="Search case, party or CNR"
                  value={term}
                  onChange={(e) => setTerm(e.target.value)}
                />
                <select
                  aria-label="Filter court"
                  value={court}
                  onChange={(e) => setCourt(e.target.value)}
                >
                  <option value="">All courts</option>
                  {courts.map((c) => (
                    <option key={c}>{c}</option>
                  ))}
                </select>
                {view === 'Tracked cases' && (
                  <select
                    aria-label="Sort cases"
                    value={sort}
                    onChange={(e) => setSort(e.target.value)}
                  >
                    <option value="date">By hearing date</option>
                    <option value="title">By case name</option>
                  </select>
                )}
              </div>
            )}
            {view === 'Court diary' && (
              <>
                <div className={s.dayTitle}>
                  <h3>{dayLabel(date, { weekday: 'long', day: 'numeric', month: 'long' })}</h3>
                  <small>
                    {agenda.length > 0 && agenda.length + ' recorded · '}Grouped by court
                  </small>
                </div>
                {[...new Set(hearings.map((r) => r.details.courtName))].map((c) => (
                  <section key={c}>
                    <h4 className={s.court}>
                      <Landmark size={15} />
                      {c || 'Court not recorded'}
                    </h4>
                    {hearings
                      .filter((r) => r.details.courtName === c)
                      .map((r) => (
                        <button key={r.id} className={s.hearing} onClick={() => setOpen(r.id)}>
                          <span>
                            <b>{r.details.item || '—'}</b>
                            <small>{r.details.hall || 'Hall unrecorded'}</small>
                          </span>
                          <span>
                            <strong>{r.details.title}</strong>
                            <small>
                              {r.details.caseNumber ||
                                r.details.cnrNumber ||
                                'Case number unrecorded'}
                            </small>
                          </span>
                          <span>
                            {r.details.stage || 'Purpose unrecorded'}
                            <small>{listingNames[r.details.listing]}</small>
                            {r.record && (
                              <small className={s.prep} data-ready={r.details.prepared}>
                                {r.details.prepared ? 'Prep ready' : 'Prep pending'}
                              </small>
                            )}
                          </span>
                          <ArrowUpRight size={14} />
                        </button>
                      ))}
                  </section>
                ))}
                {!agenda.length && (
                  <div className={s.empty}>
                    <CalendarDays size={20} />
                    <h3>{empty}</h3>
                    {next && (
                      <button onClick={() => setDate(next)}>
                        Next recorded hearing · {dayLabel(next)} →
                      </button>
                    )}
                  </div>
                )}
              </>
            )}
            {view === 'Tracked cases' && (
              <div className={s.tableWrap}>
                <table>
                  <thead>
                    <tr>
                      <th>Case / identifier</th>
                      <th>Court</th>
                      <th>Next hearing</th>
                      <th>Listing</th>
                    </tr>
                  </thead>
                  <tbody>
                    {register.map((r) => (
                      <tr key={r.id}>
                        <td>
                          <button onClick={() => setOpen(r.id)}>{r.details.title}</button>
                          <small>{r.details.caseNumber || r.details.cnrNumber}</small>
                        </td>
                        <td>{r.details.courtName || '—'}</td>
                        <td>
                          {r.details.nextHearingDate
                            ? dayLabel(r.details.nextHearingDate, { dateStyle: 'medium' })
                            : 'No date recorded'}
                        </td>
                        <td>{r.details.nextHearingDate ? listingNames[r.details.listing] : '—'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
                {!register.length && <p className={s.empty}>{empty}</p>}
              </div>
            )}
            {view === 'Court updates' && (
              <div className={s.feed}>
                {orders.error && (
                  <p role="alert">
                    Uploaded orders unavailable. <button onClick={orders.reload}>Retry</button>
                  </p>
                )}
                {updates.map((u) => (
                  <article key={u.key}>
                    <small>
                      {dayLabel(dayInIndia(new Date(u.at)), { dateStyle: 'medium' })} ·{' '}
                      {u.description}
                    </small>
                    {u.href ? (
                      <Link href={u.href}>{u.title} ↗</Link>
                    ) : (
                      <button onClick={() => setOpen(u.id)}>{u.title} ↗</button>
                    )}
                    <p>{u.detail}</p>
                  </article>
                ))}
                {!updates.length && (
                  <p>
                    {incomplete || orders.loading || orders.error
                      ? 'Update history unavailable or loading.'
                      : 'No case changes or uploaded orders recorded.'}
                  </p>
                )}
              </div>
            )}
          </section>
          <aside className={s.aside}>
            <section className={s.panel}>
              <h2>Needs attention</h2>
              {(allAttention ? attention : attention.slice(0, 4)).map((r) => (
                <button className={s.issue} key={r.id} onClick={() => setOpen(r.id)}>
                  <small>
                    {r.details.nextHearingDate === today
                      ? 'Verify today’s listing'
                      : r.details.nextHearingDate
                        ? 'Review elapsed hearing'
                        : 'Next date missing'}
                  </small>
                  <strong>{r.details.title}</strong>
                  <span>
                    {r.details.nextHearingDate
                      ? dayLabel(r.details.nextHearingDate)
                      : 'Review case record'}{' '}
                    ↗
                  </span>
                </button>
              ))}
              {!attention.length && (
                <p>{incomplete ? 'Awaiting case records.' : 'No dates need review.'}</p>
              )}
              {attention.length > 4 && (
                <button onClick={() => setAllAttention(!allAttention)}>
                  {allAttention ? 'Show fewer' : 'View all ' + attention.length}
                </button>
              )}
            </section>
            <section className={s.panel}>
              <h2>Upcoming deadlines</h2>
              {(allDue ? due : due.slice(0, 4)).map((d) => (
                <div key={d.id} className={s.task}>
                  <input
                    type="checkbox"
                    aria-label={'Complete ' + d.title}
                    onChange={() => void complete(d.record, d.id)}
                  />
                  <div>
                    <strong>{d.title}</strong>
                    <button onClick={() => setOpen(d.record.id)}>{d.record.details.title}</button>
                    <small>
                      {d.due < today ? 'Overdue · ' : ''}
                      {dayLabel(d.due)} · {deadlineNames[d.kind]}
                    </small>
                  </div>
                </div>
              ))}
              {!due.length && (
                <p>
                  {cases.error || cases.loading || !authenticated
                    ? 'Deadline records unavailable.'
                    : 'No open deadlines. Add an obligation from a tracked proceeding.'}
                </p>
              )}
              {due.length > 4 && (
                <button onClick={() => setAllDue(!allDue)}>
                  {allDue ? 'Show fewer' : 'See all deadlines'}
                </button>
              )}
            </section>
          </aside>
        </div>
        {active && !form && !legacy && (
          <Dialog open labelledBy="ct-detail" onClose={() => setOpen(null)}>
            <DialogCard>
              <DialogHeader
                title={active.details.title}
                titleId="ct-detail"
                onClose={() => setOpen(null)}
              />
              <DialogBody>
                <div className={s.details}>
                  {Object.entries({
                    'Next hearing': active.details.nextHearingDate || 'No date recorded',
                    Court: active.details.courtName,
                    'Hall / item': [active.details.hall, active.details.item]
                      .filter(Boolean)
                      .join(' / '),
                    Listing:
                      active.details.listing === 'UNVERIFIED'
                        ? 'Unverified'
                        : listingNames[active.details.listing],
                    Source:
                      active.details.source || (active.record ? 'Advocate entry' : 'Matter record'),
                    'Case number': active.details.caseNumber,
                    CNR: active.details.cnrNumber,
                    Stage: active.details.stage,
                    Advocate: active.details.advocate,
                    Preparation: active.record
                      ? active.details.prepared
                        ? 'Ready'
                        : 'Pending'
                      : '',
                    'Linked matter': matters.find((m) => m.workspaceId === active.workspaceId)
                      ?.title,
                  })
                    .filter(([, v]) => v)
                    .map(([k, v]) => (
                      <div key={k}>
                        <small>{k}</small>
                        {v}
                      </div>
                    ))}
                </div>
                {active.workspaceId && (
                  <div className={s.links}>
                    <Link href={workspaceHref(active.workspaceId, 'free-arguments')}>
                      Prepare arguments ↗
                    </Link>
                    <Link href={workspaceHref(active.workspaceId, 'documents')}>Documents ↗</Link>
                    <Link href={workspaceHref(active.workspaceId, 'drafting')}>Draft ↗</Link>
                  </div>
                )}
                {active.record && (
                  <details>
                    <summary>Case history ({active.record.history.length})</summary>
                    {active.record.history
                      .slice()
                      .reverse()
                      .map((h, i) => (
                        <p key={i}>
                          {dayLabel(dayInIndia(new Date(h.at)))} · {h.description}{' '}
                          {h.previousDate !== h.nextDate &&
                            [h.previousDate, h.nextDate].map((v) => v || 'No date').join(' → ')}
                        </p>
                      ))}
                  </details>
                )}
              </DialogBody>
              <DialogFooter>
                {active.record && (
                  <Button variant="secondary" onClick={() => setForm('deadline')}>
                    Add deadline
                  </Button>
                )}
                <Button onClick={() => (active.record ? setForm('edit') : setLegacy(active.id))}>
                  Update record
                </Button>
              </DialogFooter>
            </DialogCard>
          </Dialog>
        )}
        {legacy && (
          <HearingForm
            matters={matters}
            initial={legacy}
            onClose={() => setLegacy(null)}
            onSaved={saved}
          />
        )}
        {form && (
          <ProceedingForm
            record={form === 'create' ? undefined : active?.record}
            deadline={form === 'deadline'}
            scope={workspaceId}
            matters={matters}
            onClose={() => setForm(null)}
            onSaved={saved}
          />
        )}
      </div>
    </div>
  );
}
