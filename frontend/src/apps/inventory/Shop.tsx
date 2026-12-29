import { useEffect, useRef, useState } from 'react';
import { useMiniApp } from '../../platform';
import { Icon } from './Icon';
import styles from './inventory.module.css';
import { Status } from './Status';
import { errorMessage, gives, isBall, missingLabel, priceLabel, type Offer, type ShopData } from './types';
import { useSection } from './useSection';

/** Sección «Tienda» (IN-22 a IN-25): comprar cofres con tokens o balls y canjear balls. */
export function Shop() {
  const { api, notify } = useMiniApp();
  const { data, error, reload, update } = useSection<ShopData>('/shop');
  const [buying, setBuying] = useState(false);
  const [confirm, setConfirm] = useState<Offer | null>(null);
  const [boughtChests, setBoughtChests] = useState(false);
  const confirmRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (confirm) confirmRef.current?.focus();
  }, [confirm]);

  /** IN-23, IN-24 */
  const buy = async (offer: Offer, quantity: number) => {
    setConfirm(null);
    setBuying(true);
    try {
      update(await api.post<ShopData>(`/shop/${encodeURIComponent(offer.id)}/buy`, { quantity }));
      notify(`${isBall(offer.id) ? 'Canjeado' : 'Comprado'}: ${offer.name} ×${quantity}`);
      if (!isBall(offer.id)) setBoughtChests(true);
    } catch (e) {
      notify(errorMessage(e), 'error');
      reload();
    } finally {
      setBuying(false);
    }
  };

  const special = (o: Offer) => o.id.startsWith('special-');
  const products = data?.products ?? [];
  const groups = [
    { title: 'Cofres', offers: products.filter((o) => !special(o) && !isBall(o.id)) },
    { title: 'Cofres especiales', offers: products.filter(special) },
    { title: 'Canjear balls', offers: products.filter((o) => isBall(o.id)) },
  ];

  return (
    <>
      <Status loaded={data !== null} error={error} onRetry={reload} />
      {data && (
        <>
          <ul className={styles.balance} aria-label="Lo que tienes">
            <li>
              <Icon id="token" small />
              {priceLabel('token', 'Token', data.tokens)}
            </li>
            {data.balls.map((b) => (
              <li key={b.id}>
                <Icon id={b.id} small />
                {priceLabel(b.id, b.name, b.count)}
              </li>
            ))}
          </ul>
          {boughtChests && (
            <p className={styles.opening}>
              <a href="#/apps/lootboxes">Abrir cofres</a>
            </p>
          )}
          {groups.map((g) => (
            <section key={g.title} className={styles.group}>
              <header>
                <h3>{g.title}</h3>
              </header>
              <ul className={styles.shop} aria-label={g.title}>
                {g.offers.map((offer) => (
                  <Product
                    key={offer.id}
                    offer={offer}
                    disabled={buying || offer.max === 0}
                    onBuy={() => void buy(offer, 1)}
                    onBuyAll={() => setConfirm(offer)}
                  />
                ))}
              </ul>
            </section>
          ))}
        </>
      )}

      {confirm && (
        <div className={styles.overlay}>
          <div
            className={styles.dialog}
            role="alertdialog"
            aria-modal="true"
            aria-label={`${verb(confirm)} todo`}
            onKeyDown={(e) => {
              if (e.key === 'Escape') {
                e.preventDefault();
                e.stopPropagation();
                setConfirm(null);
              }
            }}
          >
            <h2>{verb(confirm)} todo</h2>
            <p>
              Se gastarán {priceLabel(confirm.price.id, confirm.price.name, confirm.price.count * confirm.max)}. Recibirás{' '}
              {confirm.max} × {confirm.name}.
            </p>
            <div className={styles.dialogActions}>
              <button type="button" onClick={() => setConfirm(null)}>
                Cancelar
              </button>
              <button ref={confirmRef} type="button" className={styles.primary} onClick={() => void buy(confirm, confirm.max)}>
                {verb(confirm)} todo
              </button>
            </div>
          </div>
        </div>
      )}
    </>
  );
}

/** IN-23 */
function verb(offer: Offer): string {
  return isBall(offer.id) ? 'Canjear' : 'Comprar';
}

function Product(props: { offer: Offer; disabled: boolean; onBuy: () => void; onBuyAll: () => void }) {
  const { offer, disabled, onBuy, onBuyAll } = props;
  const missing = missingLabel(offer);
  return (
    <li className={styles.product}>
      <Icon id={offer.id} />
      <div className={styles.about}>
        <span className={styles.name}>{offer.name}</span>
        <span className={styles.detail}>{gives(offer)}</span>
        {missing && <span className={styles.detail}>{missing}</span>}
        <span className={styles.price}>
          <Icon id={offer.price.id} small />
          {priceLabel(offer.price.id, offer.price.name, offer.price.count)}
        </span>
      </div>
      <div className={styles.buttons}>
        <button type="button" disabled={disabled} aria-label={`${verb(offer)}: ${offer.name}`} onClick={onBuy}>
          {verb(offer)}
        </button>
        <button
          type="button"
          disabled={disabled}
          aria-label={`${verb(offer)} todo (${offer.max}): ${offer.name}`}
          onClick={onBuyAll}
        >
          {verb(offer)} todo ({offer.max})
        </button>
      </div>
    </li>
  );
}
