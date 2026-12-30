// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.math.BigDecimal;
import java.math.BigInteger;

/** Standalone buffer ledger checks; no game, FML or Gradle startup is needed. */
public final class HologramEnergyRegression {

    private HologramEnergyRegression() {}

    public static void main(String[] args) {
        run();
        System.out.println("Hologram energy ledger regressions passed");
    }

    public static void run() {
        boundTransferRequiresExactReauthenticatedDebit();
        singleSnapshotAndLiveReadmission();
        immediatePaymentStillRequiresAuthorityAndExactReceipt();
        realWithdrawalAndSingleUse();
        runtimeConversionAndFallback();
        perCellConversionRounding();
        partialAeRefund();
        staleQuoteAndInsufficientNetwork();
    }

    private static void singleSnapshotAndLiveReadmission() {
        for (int amount = 1; amount <= 64; amount++) {
            var demand = new HologramEnergy.Demand();
            demand.ae = BigDecimal.valueOf(amount);
            demand.eu = BigInteger.ONE;
            Bank bank = new Bank(1, amount, true);
            var quote = HologramEnergy.quote(demand, bank);
            check(
                quote.affordable && quote.availableAe == amount
                    && quote.availableEu.equals(BigInteger.ONE)
                    && bank.simulations == 1
                    && bank.balanceReads == 1,
                "A quote must show exactly the balances used for admission");
            bank.ae--;
            check(
                quote.consume() == null && bank.simulations == 2 && bank.eu.equals(BigInteger.ONE),
                "A quote cannot authorize a withdrawal after power is lost");
        }
    }

    private static void immediatePaymentStillRequiresAuthorityAndExactReceipt() {
        for (int amount = 1; amount <= 64; amount++) {
            var demand = new HologramEnergy.Demand();
            demand.ae = BigDecimal.valueOf(amount);
            demand.eu = BigInteger.ONE;
            for (int outcome = 0; outcome < 4; outcome++) {
                var bank = new Bank(100, outcome == 3 ? amount - 1 : amount, true);
                bank.disconnectAfterPreview = outcome == 1;
                bank.partial = outcome == 2;
                var receipt = HologramEnergy.payNow(demand, bank);
                check(bank.simulations == 1, "An immediate debit needs one capacity simulation");
                if (outcome == 0) {
                    check(receipt != null && bank.ae == 0 && bank.eu.intValue() == 99, "Immediate debit");
                    receipt.refund();
                    receipt.refund();
                } else check(receipt == null, "Disconnected, partial or short immediate debit");
                check(
                    bank.ae == (outcome == 3 ? amount - 1 : amount) && bank.eu.intValue() == 100,
                    "Failed payment or repeated refund changed the balance");
            }
        }
    }

    private static void boundTransferRequiresExactReauthenticatedDebit() {
        for (int units = 1; units <= 64; units++) {
            double amount = units / 4.0;
            for (int outcome = 0; outcome < 4; outcome++) {
                Bank bank = new Bank(100, outcome == 3 ? amount - .25 : amount, true);
                double before = bank.ae;
                bank.disconnectAfterPreview = outcome == 1;
                bank.partial = outcome == 2;
                int[] debits = { 0 };
                boolean paid = HologramEnergy.settleTransfer(amount, bank.takeAe(amount, true), () -> {
                    debits[0]++;
                    return bank.aeAvailable() ? bank.takeAe(amount, false) : 0;
                }, bank::refundAe);
                check(paid == (outcome == 0), "A transfer needs its exact, live debit");
                check(bank.ae == (paid ? 0 : before) && bank.eu.intValue() == 100, "No EU switch or partial loss");
                check(debits[0] == (outcome == 3 ? 0 : 1) && bank.simulations == 1, "No duplicate native debit");
            }
        }
    }

    private static void realWithdrawalAndSingleUse() {
        Bank bank = new Bank(100, 100, true);
        HologramEnergy.Demand demand = new HologramEnergy.Demand();
        demand.eu = BigInteger.valueOf(37);
        demand.ae = new BigDecimal("13.5");
        HologramEnergy.Quote quote = HologramEnergy.quote(demand, bank);
        check(bank.eu.intValue() == 100 && bank.ae == 100, "quote only simulates");
        HologramEnergy.Receipt receipt = quote.consume();
        check(receipt != null && bank.eu.intValue() == 63 && bank.ae == 86.5, "real banks pay exact native amounts");
        boolean reused = false;
        try {
            quote.consume();
        } catch (IllegalStateException expected) {
            reused = true;
        }
        check(reused, "server nonce cannot pay twice");
        receipt.refund();
        receipt.refund();
        check(bank.eu.intValue() == 100 && bank.ae == 100, "placement veto refunds exactly once");
        HologramEnergy.Receipt committed = HologramEnergy.quote(demand, bank)
            .consume();
        committed.commit();
        committed.refund();
        check(bank.eu.intValue() == 63 && bank.ae == 86.5, "successful placement keeps payment");
    }

    private static void runtimeConversionAndFallback() {
        Bank bank = new Bank(1000, 0, false);
        bank.rfRatio = 25;
        bank.aeRatio = 0.5;
        HologramEnergy.Demand demand = new HologramEnergy.Demand();
        demand.rf = new BigDecimal("101");
        demand.ae = new BigDecimal("7.5");
        HologramEnergy.Quote quote = HologramEnergy.quote(demand, bank);
        check(quote.eu.equals(BigInteger.valueOf(30)), "RF and AE conversions round positive fractions up separately");
        check(quote.source.contains("unavailable"), "fallback source is explicit");
        quote.consume()
            .commit();
        check(bank.eu.intValue() == 970 && bank.ae == 0, "no AE network pays from actual wireless EU");
        bank.rfRatio = 100;
        check(HologramEnergy.quote(demand, bank).eu.intValue() == 105, "runtime conversion config is honored");
    }

    private static void partialAeRefund() {
        Bank bank = new Bank(100, 50, true);
        HologramEnergy.Demand demand = new HologramEnergy.Demand();
        demand.eu = BigInteger.TEN;
        demand.ae = BigDecimal.valueOf(20);
        HologramEnergy.Quote quote = HologramEnergy.quote(demand, bank);
        bank.partial = true;
        check(quote.consume() == null, "partial AE withdrawal cannot authorize a full buffer");
        check(bank.eu.intValue() == 100 && bank.ae == 50, "partial withdrawal and prior EU are both refunded");
    }

    private static void perCellConversionRounding() {
        Bank bank = new Bank(10, 0, false);
        bank.rfRatio = 25;
        HologramEnergy.Demand first = new HologramEnergy.Demand();
        first.rf = BigDecimal.ONE;
        HologramEnergy.Demand second = new HologramEnergy.Demand();
        second.rf = BigDecimal.ONE;
        BigInteger quotedBills = HologramEnergy.quote(first, bank).eu.add(HologramEnergy.quote(second, bank).eu);
        check(
            quotedBills.equals(BigInteger.valueOf(2)),
            "separate cell bills retain both positive fractional EU ceilings");
        HologramEnergy.quote(first, bank)
            .consume()
            .commit();
        HologramEnergy.quote(second, bank)
            .consume()
            .commit();
        check(bank.eu.equals(BigInteger.valueOf(8)), "actual per-cell deductions equal summed quoted bills");
    }

    private static void staleQuoteAndInsufficientNetwork() {
        Bank bank = new Bank(100, 50, true);
        HologramEnergy.Demand demand = new HologramEnergy.Demand();
        demand.ae = BigDecimal.valueOf(20);
        HologramEnergy.Quote quote = HologramEnergy.quote(demand, bank);
        bank.connected = false;
        check(quote.consume() == null && bank.eu.intValue() == 100, "disconnected quoted network is revalidated");
        bank.connected = true;
        bank.ae = 5;
        quote = HologramEnergy.quote(demand, bank);
        check(
            !quote.affordable && quote.consume() == null && bank.eu.intValue() == 100,
            "connected but underfunded AE does not silently switch to EU");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Bank implements HologramEnergy.Bank {

        BigInteger eu;
        double ae;
        boolean connected, partial, disconnectAfterPreview;
        int simulations, balanceReads;
        double rfRatio = 100, aeRatio = 0.5;

        Bank(long eu, double ae, boolean connected) {
            this.eu = BigInteger.valueOf(eu);
            this.ae = ae;
            this.connected = connected;
        }

        public BigInteger euAvailable() {
            balanceReads++;
            return eu;
        }

        public boolean takeEu(BigInteger amount) {
            if (eu.compareTo(amount) < 0) return false;
            eu = eu.subtract(amount);
            return true;
        }

        public void refundEu(BigInteger amount) {
            eu = eu.add(amount);
        }

        public boolean aeAvailable() {
            return connected;
        }

        public double takeAe(double amount, boolean simulate) {
            if (simulate) {
                simulations++;
                if (disconnectAfterPreview) connected = false;
            }
            double taken = Math.min(ae, amount);
            if (!simulate) {
                if (partial) taken /= 2;
                ae -= taken;
            }
            return taken;
        }

        public void refundAe(double amount) {
            ae += amount;
        }

        public double rfToEuPerHundred() {
            return rfRatio;
        }

        public double aeToEu() {
            return aeRatio;
        }
    }
}
