import { useCallback, useEffect, useRef, useState, type CSSProperties } from 'react';
import { useAppState, useMiniApp } from '../../platform';
import styles from './lootboxes.module.css';
import {
  best,
  chestsLabel,
  confirmLabel,
  errorMessage,
  ITEM_MS,
  KINDS,
  numberLabel,
  rarity,
  SHAKE_MS,
  summarize,
  SUMMARY_MS,
  type Chest,
  type Item,
  type Kind,
  type Opened,
} from './types';

/** Lo que se está mostrando: un cofre abierto (LB-22) o el resumen de «Abrir todos» (LB-23), y como qué tipo se abrió. */
type Shown = ({ kind: 'one'; opened: Opened } | { kind: 'all'; opened: Opened[] }) & { chest: Kind };

/** LB-24 */
function reducedMotion(): boolean {
  return typeof window.matchMedia === 'function' && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
}

/** El paso final: tras el temblor, uno por recompensa en un cofre; uno solo en el resumen. */
function lastStep(shown: Shown): number {
  return shown.kind === 'one' ? 1 + shown.opened.items.length : 1;
}

/** LB-22, LB-42: una recompensa, con su orbe o su sprite; count, en el resumen (LB-23). */
function Reward({ item, count }: { item: Item; count?: number }) {
  const r = rarity(item.rarity);
  return (
    <li className={styles.reward}>
      {item.sprite ? (
        <img className={styles.sprite} src={item.sprite} alt="" />
      ) : (
        <span className={styles.orb} style={{ '--rarity': r.color } as CSSProperties} aria-hidden="true" />
      )}
      <span className={styles.name}>{item.name}</span>
      <span className={styles.rarity} style={{ color: r.color }}>
        {r.label}
      </span>
      {item.number !== undefined && <span className={styles.detail}>{numberLabel(item.number)}</span>}
      {count === undefined && item.duplicateOf && <span className={styles.detail}>{item.duplicateOf} repetido</span>}
      {count !== undefined && <span className={styles.amount}>×{count}</span>}
    </li>
  );
}

/**
 * «Lootboxes» (LB-20 a LB-42): abrir los cofres desbloqueados, como básicos o de Pokémon, con una animación breve que se
 * puede saltar.
 */
export function LootboxesApp() {
  const { api, active, notify } = useMiniApp();
  const [chests, setChests] = useState<Chest[] | null>(null);
  const [savedKind, setKind] = useAppState<Kind>('kind', 'basic');
  const kind: Kind = savedKind === 'pokemon' ? 'pokemon' : 'basic';
  const [pokedex, setPokedex] = useState(false);
  const [downloading, setDownloading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [opening, setOpening] = useState(false);
  const [confirmAll, setConfirmAll] = useState(false);
  const [shown, setShown] = useState<Shown | null>(null);
  const [step, setStep] = useState(0);
  const confirmRef = useRef<HTMLDivElement>(null);

  const load = useCallback(async () => {
    try {
      const r = await api.get<{ chests: Chest[]; pokedex: boolean }>('/chests');
      setChests(r.chests);
      setPokedex(r.pokedex);
      setError(null);
    } catch (e) {
      setError(errorMessage(e));
    }
  }, [api]);

  // LB-27: al abrirse y cada vez que vuelve a mostrarse.
  useEffect(() => {
    if (active) void load();
  }, [active, load]);

  const final = shown ? lastStep(shown) : 0;
  const animating = shown !== null && step < final;
  const skip = useCallback(() => setStep(final), [final]);

  // LB-22, LB-23: cada paso de la animación; LB-24: sin animación si se pide menos movimiento o está oculta.
  useEffect(() => {
    if (!shown || step >= final) return;
    if (!active || reducedMotion()) {
      setStep(final);
      return;
    }
    const delay = step === 0 ? (shown.kind === 'one' ? SHAKE_MS : SUMMARY_MS) : ITEM_MS;
    const timer = window.setTimeout(() => setStep((s) => s + 1), delay);
    return () => window.clearTimeout(timer);
  }, [shown, step, final, active]);

  // LB-22: Enter, Espacio o Esc saltan al resultado.
  useEffect(() => {
    if (!animating || !active) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Enter' || e.key === ' ' || e.key === 'Escape') {
        e.preventDefault();
        e.stopPropagation();
        skip();
      }
    };
    document.addEventListener('keydown', onKey, true);
    return () => document.removeEventListener('keydown', onKey, true);
  }, [animating, active, skip]);

  useEffect(() => {
    if (confirmAll) confirmRef.current?.querySelector<HTMLElement>('button[data-primary]')?.focus();
  }, [confirmAll]);

  const show = (next: Shown) => {
    setStep(0);
    setShown(next);
  };

  /** LB-21: el más antiguo. */
  const openNext = async () => {
    const next = chests?.[0];
    if (!next) return;
    setOpening(true);
    try {
      const opened = await api.post<Opened>(`/chests/${encodeURIComponent(next.id)}/open`, { kind });
      setChests((list) => (list ?? []).filter((c) => c.id !== next.id));
      show({ kind: 'one', opened, chest: kind });
    } catch (e) {
      notify(errorMessage(e), 'error');
      void load();
    } finally {
      setOpening(false);
    }
  };

  /** LB-23 */
  const openAll = async () => {
    setConfirmAll(false);
    setOpening(true);
    try {
      const r = await api.post<{ opened: Opened[] }>('/chests/open-all', { kind });
      setChests([]);
      show({ kind: 'all', opened: r.opened, chest: kind });
    } catch (e) {
      notify(errorMessage(e), 'error');
      void load();
    } finally {
      setOpening(false);
    }
  };

  /** LB-41 */
  const download = async () => {
    setDownloading(true);
    try {
      await api.post('/pokedex/download');
      setPokedex(true);
    } catch (e) {
      notify(errorMessage(e), 'error');
    } finally {
      setDownloading(false);
    }
  };

  const count = chests?.length ?? 0;
  const missingPokedex = kind === 'pokemon' && !pokedex;
  const disabled = opening || animating || count === 0 || missingPokedex;
  const opened = step >= 1;
  const glow = shown ? rarity(best(shown.kind === 'one' ? shown.opened.items : shown.opened.flatMap((o) => o.items))) : null;
  const revealed = shown?.kind === 'one' ? shown.opened.items.slice(0, Math.max(0, step - 1)) : [];
  const summary = shown?.kind === 'all' ? summarize(shown.opened) : [];

  return (
    <div className={styles.app}>
      {error && (
        <div className={styles.error} role="alert">
          <span>{error}</span>
          <button type="button" onClick={() => void load()}>
            Reintentar
          </button>
        </div>
      )}
      {!chests && !error && <p className={styles.muted}>Cargando…</p>}
      {chests && (
        <>
          <h2 className={styles.count}>{count > 0 ? chestsLabel(count) : 'No hay cofres para abrir'}</h2>

          <fieldset className={styles.kinds} disabled={opening || animating}>
            <legend>Tipo de cofre</legend>
            {KINDS.map((k) => (
              <label key={k.id} className={styles.kind}>
                <input type="radio" name="lootboxes-kind" checked={kind === k.id} onChange={() => setKind(k.id)} />
                {k.label}
              </label>
            ))}
          </fieldset>

          <div
            className={styles.stage}
            data-testid="stage"
            aria-live="polite"
            onClick={animating ? skip : undefined}
            style={glow ? ({ '--rarity': glow.color } as CSSProperties) : undefined}
          >
            <div
              className={[
                styles.chest,
                kind === 'pokemon' ? styles.pokemon : '',
                animating && step === 0 ? styles.shaking : '',
                shown && opened ? styles.open : '',
              ]
                .filter(Boolean)
                .join(' ')}
              data-kind={kind}
              data-testid="chest"
              aria-hidden="true"
            >
              <span className={styles.lid} />
              <span className={styles.base} />
              {shown && opened && <span className={styles.flash} />}
            </div>
            {animating && <p className={styles.hint}>Pulsa para saltar la animación</p>}
          </div>

          {shown?.kind === 'one' && revealed.length > 0 && (
            <ul className={styles.rewards} aria-label="Recompensas">
              {revealed.map((item, i) => (
                <Reward key={i} item={item} />
              ))}
            </ul>
          )}

          {shown?.kind === 'all' && opened && (
            <div className={styles.summary}>
              <h3>
                {shown.opened.length === 1 ? 'Has abierto 1 cofre' : `Has abierto ${shown.opened.length} cofres`}
              </h3>
              <ul className={styles.rewards} aria-label="Resumen">
                {summary.map(({ item, count: n }) => (
                  <Reward key={item.id} item={item} count={n} />
                ))}
              </ul>
              {shown.chest === 'pokemon' && summary.some(({ item }) => item.number === undefined) && (
                <p className={styles.muted}>Los orbes son de Pokémon repetidos.</p>
              )}
            </div>
          )}

          {shown && !animating && (
            <p>
              {shown.chest === 'pokemon' ? (
                <a href="#/apps/inventory/pokedex">Ver Pokédex</a>
              ) : (
                <a href="#/apps/inventory">Ver inventario</a>
              )}
            </p>
          )}

          {missingPokedex && (
            <div className={styles.download}>
              <p>
                El cofre de Pokémon necesita la Pokédex de la primera generación. Se descarga una sola vez de PokéAPI
                (menos de 1 MB) y se guarda en este equipo.
              </p>
              <button type="button" className={styles.primary} disabled={downloading} onClick={() => void download()}>
                {downloading ? 'Descargando…' : 'Descargar la Pokédex'}
              </button>
            </div>
          )}

          <div className={styles.actions}>
            <button type="button" className={styles.primary} disabled={disabled} onClick={() => void openNext()}>
              Abrir
            </button>
            <button type="button" disabled={disabled} onClick={() => setConfirmAll(true)}>
              Abrir todos ({count})
            </button>
          </div>

          {count === 0 && (
            <p className={styles.muted}>
              No hay cofres para abrir. Se consiguen con los PE cerrados en Gestask y se abren desde las 8:00 del día
              siguiente.
            </p>
          )}
        </>
      )}

      {confirmAll && (
        <div className={styles.overlay}>
          <div
            ref={confirmRef}
            className={styles.dialog}
            role="alertdialog"
            aria-modal="true"
            aria-label="Abrir todos los cofres"
            onKeyDown={(e) => {
              if (e.key === 'Escape') {
                e.preventDefault();
                e.stopPropagation();
                setConfirmAll(false);
              }
            }}
          >
            <h2>Abrir todos los cofres</h2>
            <div className={styles.dialogBody}>
              <p>{confirmLabel(count, kind)}</p>
              <div className={styles.dialogActions}>
                <button type="button" onClick={() => setConfirmAll(false)}>
                  Cancelar
                </button>
                <button type="button" data-primary className={styles.primary} onClick={() => void openAll()}>
                  Abrir todos
                </button>
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
