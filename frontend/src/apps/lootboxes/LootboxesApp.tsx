import { useCallback, useEffect, useRef, useState, type CSSProperties } from 'react';
import { useAppState, useMiniApp } from '../../platform';
import styles from './lootboxes.module.css';
import {
  best,
  chestsLabel,
  confirmLabel,
  errorMessage,
  groups,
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

/** Lo que se está mostrando: un cofre abierto (LB-22) o el resumen de «Abrir todos» (LB-23), y de qué tipo era. */
type Shown = ({ kind: 'one'; opened: Opened } | { kind: 'all'; opened: Opened[] }) & { chest: Kind };

/** LB-24 */
function reducedMotion(): boolean {
  return typeof window.matchMedia === 'function' && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
}

/** El paso final: tras el temblor, uno por recompensa en un cofre; uno solo en el resumen. */
function lastStep(shown: Shown): number {
  return shown.kind === 'one' ? 1 + shown.opened.items.length : 1;
}

/** LB-22, LB-42: una recompensa, con su orbe, su ball o su sprite; count, en el resumen (LB-23). */
function Reward({ item, count }: { item: Item; count?: number }) {
  const r = rarity(item.rarity);
  return (
    <li className={styles.reward}>
      {item.sprite ? (
        <img className={styles.sprite} src={item.sprite} alt="" />
      ) : item.id.startsWith('ball-') ? (
        <span className={styles.ball} data-ball={item.id} aria-hidden="true" />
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
 * «Lootboxes» (LB-20 a LB-42): abrir los cofres comprados en la Tienda de «Inventario», por tipo, con una animación
 * breve que se puede saltar.
 */
export function LootboxesApp() {
  const { api, active, notify } = useMiniApp();
  const [chests, setChests] = useState<Chest[] | null>(null);
  const [savedKind, setKind] = useAppState<string>('kind', 'basic');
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

  // LB-28: el último elegido o, si no quedan, el primero.
  const available = groups(chests ?? []);
  const selected = available.find((g) => g.kind.id === savedKind) ?? available[0];
  const kind = selected?.kind;

  const show = (next: Shown) => {
    setStep(0);
    setShown(next);
  };

  /** LB-21: el más antiguo del tipo elegido. */
  const openNext = async () => {
    const next = chests?.find((c) => c.kind === kind?.id);
    if (!next || !kind) return;
    setOpening(true);
    try {
      const opened = await api.post<Opened>(`/chests/${encodeURIComponent(next.id)}/open`);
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
    if (!kind) return;
    setOpening(true);
    try {
      const r = await api.post<{ opened: Opened[] }>('/chests/open-all', { kind: kind.id });
      setChests((list) => (list ?? []).filter((c) => c.kind !== kind.id));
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

  const total = chests?.length ?? 0;
  const count = selected?.count ?? 0;
  const disabled = opening || animating || !kind || (kind.id !== 'basic' && !pokedex);
  // LB-25: con un resultado a la vista, el cofre del que salió.
  const drawn = shown?.chest ?? kind ?? KINDS[0];
  const opened = step >= 1;
  const glow = shown ? rarity(best(shown.kind === 'one' ? shown.opened.items : shown.opened.flatMap((o) => o.items))) : null;
  const revealed = shown?.kind === 'one' ? shown.opened.items.slice(0, Math.max(0, step - 1)) : [];
  const summary = shown?.kind === 'all' ? summarize(shown.opened) : [];
  const items = shown?.kind === 'one' ? shown.opened.items : summary.map((s) => s.item);
  // LB-40, LB-42: un cofre especial solo da balls si ya no faltaba ninguno.
  const refunded = shown?.chest.rarity !== undefined && items.some((i) => i.number === undefined);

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
          <h2 className={styles.count}>{total > 0 ? chestsLabel(total) : 'No hay cofres para abrir'}</h2>

          {available.length > 0 && (
            <fieldset className={styles.kinds} disabled={opening || animating}>
              <legend>Tipo de cofre</legend>
              {available.map((g) => (
                <label key={g.kind.id} className={styles.kind}>
                  <input
                    type="radio"
                    name="lootboxes-kind"
                    checked={g === selected}
                    onChange={() => setKind(g.kind.id)}
                  />
                  {g.kind.label} ×{g.count}
                </label>
              ))}
            </fieldset>
          )}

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
                drawn.id === 'basic' ? '' : styles.pokemon,
                animating && step === 0 ? styles.shaking : '',
                shown && opened ? styles.open : '',
              ]
                .filter(Boolean)
                .join(' ')}
              data-kind={drawn.id}
              style={drawn.rarity ? ({ '--lid': rarity(drawn.rarity).color } as CSSProperties) : undefined}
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
              {shown.chest.id === 'pokemon' && items.some((i) => i.number === undefined) && (
                <p className={styles.muted}>Los orbes y las balls son de Pokémon repetidos.</p>
              )}
            </div>
          )}

          {shown && !animating && refunded && (
            <p className={styles.muted}>Ya tenías todos los Pokémon de esa rareza: recuperas las balls.</p>
          )}

          {shown && !animating && (
            <p>
              {shown.chest.id === 'basic' ? (
                <a href="#/apps/inventory">Ver inventario</a>
              ) : (
                <a href="#/apps/inventory/pokedex">Ver Pokédex</a>
              )}
            </p>
          )}

          {!pokedex && (
            <div className={styles.download}>
              <p>
                Los cofres de Pokémon necesitan la Pokédex de la primera generación. Se descarga una sola vez de PokéAPI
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

          {total === 0 && (
            <p className={styles.muted}>
              No hay cofres para abrir. Se compran con tokens en la Tienda del inventario.{' '}
              <a href="#/apps/inventory/shop">Ir a la Tienda</a>
            </p>
          )}
        </>
      )}

      {confirmAll && kind && (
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
