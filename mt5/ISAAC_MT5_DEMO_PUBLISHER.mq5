//+------------------------------------------------------------------+
//| ISAAC_MT5_DEMO_PUBLISHER.mq5                                     |
//| Read-only EURUSD DEMO market-data publisher. Never places orders.|
//+------------------------------------------------------------------+
#property strict
#property version   "1.10"
#property description "Publishes EURUSD DEMO quotes and closed M15/H1/H4 candles to the ISAAC read-only bridge."

input string BridgeUrl = "https://YOUR-SECURE-BRIDGE-DOMAIN";
input string PublishToken = "SET_A_LONG_RANDOM_PUBLISH_TOKEN";
input int PublishEverySeconds = 2;
input int CandleCount = 60;

int hEma50H1 = INVALID_HANDLE;
int hEma200H1 = INVALID_HANDLE;
int hEma50H4 = INVALID_HANDLE;
int hEma200H4 = INVALID_HANDLE;
int hRsiM15 = INVALID_HANDLE;
int hAtrH1 = INVALID_HANDLE;
int hAdxH1 = INVALID_HANDLE;
datetime lastWarning = 0;

bool ReadIndicator(const int handle, const int buffer, double &value)
{
   if(handle == INVALID_HANDLE) return false;
   double data[];
   ArraySetAsSeries(data, true);
   if(CopyBuffer(handle, buffer, 1, 1, data) != 1) return false;
   value = data[0];
   return MathIsValidNumber(value);
}

string SerializeRates(MqlRates &rates[], const int count)
{
   string json = "[";
   for(int i = count - 1; i >= 0; i--)
   {
      if(i != count - 1) json += ",";
      json += StringFormat("{\"time\":%I64d,\"open\":%s,\"high\":%s,\"low\":%s,\"close\":%s}",
         (long)rates[i].time, DoubleToString(rates[i].open, _Digits),
         DoubleToString(rates[i].high, _Digits), DoubleToString(rates[i].low, _Digits),
         DoubleToString(rates[i].close, _Digits));
   }
   return json + "]";
}

int OnInit()
{
   if(AccountInfoInteger(ACCOUNT_TRADE_MODE) != ACCOUNT_TRADE_MODE_DEMO)
   {
      Print("ISAAC publisher blocked: DEMO account required.");
      return INIT_FAILED;
   }
   if(StringFind(_Symbol, "EURUSD") != 0)
   {
      Print("ISAAC publisher blocked: attach to EURUSD or broker EURUSD suffix symbol only.");
      return INIT_FAILED;
   }
   if(StringFind(BridgeUrl, "https://") != 0 || StringLen(PublishToken) < 24)
   {
      Print("Configure an HTTPS bridge URL and a long publish token.");
      return INIT_PARAMETERS_INCORRECT;
   }
   hEma50H1 = iMA(_Symbol, PERIOD_H1, 50, 0, MODE_EMA, PRICE_CLOSE);
   hEma200H1 = iMA(_Symbol, PERIOD_H1, 200, 0, MODE_EMA, PRICE_CLOSE);
   hEma50H4 = iMA(_Symbol, PERIOD_H4, 50, 0, MODE_EMA, PRICE_CLOSE);
   hEma200H4 = iMA(_Symbol, PERIOD_H4, 200, 0, MODE_EMA, PRICE_CLOSE);
   hRsiM15 = iRSI(_Symbol, PERIOD_M15, 14, PRICE_CLOSE);
   hAtrH1 = iATR(_Symbol, PERIOD_H1, 14);
   hAdxH1 = iADX(_Symbol, PERIOD_H1, 14);
   if(hEma50H1 == INVALID_HANDLE || hEma200H1 == INVALID_HANDLE ||
      hEma50H4 == INVALID_HANDLE || hEma200H4 == INVALID_HANDLE ||
      hRsiM15 == INVALID_HANDLE || hAtrH1 == INVALID_HANDLE || hAdxH1 == INVALID_HANDLE)
   {
      Print("Could not initialize one or more indicator handles.");
      return INIT_FAILED;
   }
   // Keep the publisher from flooding the bridge or blocking the EA thread too frequently.
   EventSetTimer((int)MathMax(2, PublishEverySeconds));
   Print("ISAAC read-only DEMO publisher started for ", _Symbol);
   PublishSnapshot();
   return INIT_SUCCEEDED;
}

void OnDeinit(const int reason)
{
   EventKillTimer();
   if(hEma50H1 != INVALID_HANDLE) IndicatorRelease(hEma50H1);
   if(hEma200H1 != INVALID_HANDLE) IndicatorRelease(hEma200H1);
   if(hEma50H4 != INVALID_HANDLE) IndicatorRelease(hEma50H4);
   if(hEma200H4 != INVALID_HANDLE) IndicatorRelease(hEma200H4);
   if(hRsiM15 != INVALID_HANDLE) IndicatorRelease(hRsiM15);
   if(hAtrH1 != INVALID_HANDLE) IndicatorRelease(hAtrH1);
   if(hAdxH1 != INVALID_HANDLE) IndicatorRelease(hAdxH1);
}

void OnTimer() { PublishSnapshot(); }

void PublishSnapshot()
{
   if(AccountInfoInteger(ACCOUNT_TRADE_MODE) != ACCOUNT_TRADE_MODE_DEMO) return;
   MqlTick tick;
   if(!SymbolInfoTick(_Symbol, tick) || tick.bid <= 0 || tick.ask < tick.bid) return;
   MqlRates rates[];
   ArraySetAsSeries(rates, true);
   int wanted = (int)MathMax(10, MathMin(60, CandleCount));
   int copied = CopyRates(_Symbol, PERIOD_M15, 1, wanted, rates);
   if(copied < 10) return;
   MqlRates m5Rates[], h1Rates[], h4Rates[];
   ArraySetAsSeries(m5Rates, true);
   ArraySetAsSeries(h1Rates, true);
   ArraySetAsSeries(h4Rates, true);
   int m5Copied = CopyRates(_Symbol, PERIOD_M5, 1, wanted, m5Rates);
   int h1Copied = CopyRates(_Symbol, PERIOD_H1, 1, wanted, h1Rates);
   int h4Copied = CopyRates(_Symbol, PERIOD_H4, 1, wanted, h4Rates);
   if(m5Copied < 10 || h1Copied < 10 || h4Copied < 10) return;
   double ema50h1, ema200h1, ema50h4, ema200h4, rsi, atr, adx;
   if(!ReadIndicator(hEma50H1, 0, ema50h1) || !ReadIndicator(hEma200H1, 0, ema200h1) ||
      !ReadIndicator(hEma50H4, 0, ema50h4) || !ReadIndicator(hEma200H4, 0, ema200h4) ||
      !ReadIndicator(hRsiM15, 0, rsi) || !ReadIndicator(hAtrH1, 0, atr) || !ReadIndicator(hAdxH1, 0, adx)) return;

   string candles = "[";
   for(int i = copied - 1; i >= 0; i--)
   {
      if(i != copied - 1) candles += ",";
      candles += StringFormat("{\"time\":%I64d,\"open\":%s,\"high\":%s,\"low\":%s,\"close\":%s}",
         (long)rates[i].time, DoubleToString(rates[i].open, _Digits),
         DoubleToString(rates[i].high, _Digits), DoubleToString(rates[i].low, _Digits),
         DoubleToString(rates[i].close, _Digits));
   }
   candles += "]";
   string candlesM5 = SerializeRates(m5Rates, m5Copied);
   string candlesH1 = SerializeRates(h1Rates, h1Copied);
   string candlesH4 = SerializeRates(h4Rates, h4Copied);

   long timestampMs = (long)TimeGMT() * 1000;
   string payload = StringFormat(
      "{\"symbol\":\"EURUSD\",\"account_mode\":\"DEMO\",\"timestamp_ms\":%I64d,\"bid\":%s,\"ask\":%s,\"balance\":%s,\"equity\":%s,\"floating_profit\":%s,\"account_currency\":\"%s\",\"candles\":%s,\"candles_m5\":%s,\"candles_h1\":%s,\"candles_h4\":%s,\"indicators\":{\"ema50_h1\":%s,\"ema200_h1\":%s,\"ema50_h4\":%s,\"ema200_h4\":%s,\"rsi14_m15\":%s,\"atr14_h1\":%s,\"adx14_h1\":%s},\"signal\":{\"label\":\"NO TRADE\",\"reason\":\"Read-only publisher: strategy signal engine not yet validated\"},\"observations\":[\"MT5 DEMO publisher heartbeat received\",\"Closed M15 candles and indicator values published\"]}",
      timestampMs, DoubleToString(tick.bid, _Digits), DoubleToString(tick.ask, _Digits),
      DoubleToString(AccountInfoDouble(ACCOUNT_BALANCE), 2),
      DoubleToString(AccountInfoDouble(ACCOUNT_EQUITY), 2),
      DoubleToString(AccountInfoDouble(ACCOUNT_PROFIT), 2),
      AccountInfoString(ACCOUNT_CURRENCY), candles, candlesM5, candlesH1, candlesH4,
      DoubleToString(ema50h1, _Digits), DoubleToString(ema200h1, _Digits),
      DoubleToString(ema50h4, _Digits), DoubleToString(ema200h4, _Digits),
      DoubleToString(rsi, 2), DoubleToString(atr, _Digits), DoubleToString(adx, 2));

   char requestData[];
   int copiedChars = StringToCharArray(payload, requestData, 0, WHOLE_ARRAY, CP_UTF8);
   if(copiedChars <= 1) return;
   ArrayResize(requestData, copiedChars - 1);
   char response[];
   string responseHeaders;
   string headers = "Content-Type: application/json\r\nAuthorization: Bearer " + PublishToken + "\r\n";
   int status = WebRequest("POST", BridgeUrl + "/api/mt5/publish", headers, 2000,
                           requestData, ArraySize(requestData), response, responseHeaders);
   if(status != 202 && TimeCurrent() - lastWarning >= 30)
   {
      lastWarning = TimeCurrent();
      Print("ISAAC bridge publish failed. HTTP/status=", status, ", error=", GetLastError());
   }
}

// This EA intentionally contains no OrderSend, CTrade, PositionOpen or trade-modification calls.