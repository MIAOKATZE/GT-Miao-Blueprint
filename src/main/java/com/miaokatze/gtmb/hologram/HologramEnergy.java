// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.UUID;

/** Server-only quotes and single-use receipts for retained device buffers. Never accesses item energy. */
public final class HologramEnergy {

    private HologramEnergy() {}

    public static final class Demand {

        public BigInteger eu = BigInteger.ZERO;
        public BigDecimal rf = BigDecimal.ZERO;
        public BigDecimal ae = BigDecimal.ZERO;

        public Demand merge(Demand other) {
            if (other != null) {
                eu = eu.add(other.eu);
                rf = rf.add(other.rf);
                ae = ae.add(other.ae);
            }
            return this;
        }

        public boolean empty() {
            return eu.signum() == 0 && rf.signum() == 0 && ae.signum() == 0;
        }

        private void validate() {
            if (eu.signum() < 0 || rf.signum() < 0 || ae.signum() < 0)
                throw new IllegalArgumentException("Negative buffer demand");
        }
    }

    /** A bank instance binds the placing player and their currently authenticated network. */
    public interface Bank {

        BigInteger euAvailable();

        boolean takeEu(BigInteger amount);

        void refundEu(BigInteger amount);

        boolean aeAvailable();

        double takeAe(double amount, boolean simulate);

        void refundAe(double amount);

        double rfToEuPerHundred();

        double aeToEu();

        default String sourceKey() {
            return "";
        }
    }

    public static final class Quote {

        public final UUID nonce = UUID.randomUUID();
        public final BigInteger eu;
        public final double ae;
        public final String source;
        public final boolean affordable;
        public final BigInteger availableEu;
        public final double availableAe;
        private final Bank bank;
        private boolean consumed;

        private Quote(Bank bank, BigInteger eu, double ae, String source, boolean representable) {
            this.bank = bank;
            this.eu = eu;
            this.ae = ae;
            this.source = source;
            this.availableEu = bank.euAvailable();
            this.availableAe = ae > 0 ? bank.takeAe(ae, true) : 0;
            this.affordable = representable && availableEu.compareTo(eu) >= 0 && availableAe >= ae;
        }

        /** Rechecks and pays from this quote's bound banks. Preview values cannot authorize restoration. */
        public synchronized Receipt consume() {
            return consume(true);
        }

        private Receipt consume(boolean previewed) {
            if (consumed) throw new IllegalStateException("Energy quote already consumed");
            consumed = true;
            if (!affordable) return null;
            BigInteger paidEu = BigInteger.ZERO;
            double paidAe = 0;
            try {
                if (ae > 0 && (!bank.aeAvailable() || previewed && bank.takeAe(ae, true) < ae)) return null;
                if (eu.signum() > 0) {
                    if (!bank.takeEu(eu)) return null;
                    paidEu = eu;
                }
                if (ae > 0) {
                    paidAe = bank.takeAe(ae, false);
                    if (!Double.isFinite(paidAe) || paidAe < 0 || paidAe > ae)
                        throw new IllegalStateException("Invalid AE extraction receipt");
                    if (paidAe < ae) {
                        if (paidAe > 0) bank.refundAe(paidAe);
                        paidAe = 0;
                        if (paidEu.signum() > 0) bank.refundEu(paidEu);
                        paidEu = BigInteger.ZERO;
                        return null;
                    }
                }
                return new Receipt(bank, paidEu, paidAe, source);
            } catch (RuntimeException | LinkageError failure) {
                if (paidAe > 0) bank.refundAe(paidAe);
                if (paidEu.signum() > 0) bank.refundEu(paidEu);
                throw failure;
            }
        }
    }

    public static final class Receipt {

        public final BigInteger eu;
        public final double ae;
        public final String source;
        final String networkKey;
        private final Bank bank;
        private boolean settled;

        private Receipt(Bank bank, BigInteger eu, double ae, String source) {
            this.bank = bank;
            this.eu = eu;
            this.ae = ae;
            this.source = source;
            this.networkKey = bank.sourceKey();
        }

        public synchronized void commit() {
            if (settled) throw new IllegalStateException("Energy receipt already settled");
            settled = true;
        }

        /** Banks must queue undeliverable refunds; calling this twice never issues a second refund. */
        public synchronized void refund() {
            if (settled) return;
            settled = true;
            if (ae > 0) bank.refundAe(ae);
            if (eu.signum() > 0) bank.refundEu(eu);
        }
    }

    /** Reconstitute only an unsettled, owner-authenticated construction journal receipt. */
    static Receipt resumeReceipt(Bank bank, BigInteger eu, double ae, String source) {
        if (eu.signum() < 0 || !Double.isFinite(ae) || ae < 0)
            throw new IllegalArgumentException("Invalid persisted energy receipt");
        return new Receipt(bank, eu, ae, source);
    }

    /** Immediate AE-only transfer. The native debit callback must reauthenticate after the capacity check. */
    static boolean settleTransfer(double amount, double available, java.util.function.DoubleSupplier authorizedDebit,
        java.util.function.DoubleConsumer refund) {
        if (!(amount > 0) || !Double.isFinite(amount) || !Double.isFinite(available) || available < amount)
            return false;
        double paid = authorizedDebit.getAsDouble();
        if (!Double.isFinite(paid) || paid < 0 || paid > amount)
            throw new IllegalStateException("Invalid AE extraction receipt");
        if (paid == amount) return true;
        if (paid > 0) refund.accept(paid);
        return false;
    }

    /** No intervening owner callback or escaped quote. Live authority and actual extraction are still required. */
    static Receipt payNow(Demand demand, Bank bank) {
        return quote(demand, bank).consume(false);
    }

    public static Quote quote(Demand demand, Bank bank) {
        demand.validate();
        BigInteger eu = demand.eu;
        if (demand.rf.signum() > 0) eu = eu.add(
            convert(demand.rf, bank.rfToEuPerHundred()).divide(new BigDecimal(100), 0, RoundingMode.CEILING)
                .toBigIntegerExact());
        boolean networkAe = demand.ae.signum() > 0 && bank.aeAvailable();
        double ae = 0;
        if (networkAe) {
            ae = demand.ae.doubleValue();
            // Never restore more than the native double API can represent or was actually asked to pay.
            if (!Double.isFinite(ae) || ae <= 0
                || BigDecimal.valueOf(ae)
                    .compareTo(demand.ae) != 0)
                return new Quote(bank, eu, 0, "AE network: unsupported amount precision", false);
        } else if (demand.ae.signum() > 0) {
            eu = eu.add(
                convert(demand.ae, bank.aeToEu()).setScale(0, RoundingMode.CEILING)
                    .toBigIntegerExact());
        }
        String source = networkAe ? (eu.signum() > 0 ? "AE network + wireless EU" : "AE network")
            : demand.ae.signum() > 0 ? "wireless EU (AE network unavailable)"
                : demand.rf.signum() > 0 ? "wireless EU (RF conversion)" : "wireless EU";
        return new Quote(bank, eu, ae, source, true);
    }

    private static BigDecimal convert(BigDecimal amount, double factor) {
        if (!Double.isFinite(factor) || factor <= 0)
            throw new IllegalStateException("Invalid runtime energy conversion");
        return amount.multiply(BigDecimal.valueOf(factor));
    }
}
