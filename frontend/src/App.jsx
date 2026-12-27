import React, { useEffect, useRef, useState } from "react";

const API = "/api";

function mergeChatMessages(current, incoming) {
  const messages = new Map([...current, ...incoming].map((message) => [message.id, message]));
  return [...messages.values()].sort((left, right) => left.id - right.id).slice(-50);
}

export default function App() {
  const [token, setToken] = useState(() => localStorage.getItem("krikbuzz-token") || "");
  const [user, setUser] = useState(() => JSON.parse(localStorage.getItem("krikbuzz-user") || "null"));
  const [authMode, setAuthMode] = useState("login");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [name, setName] = useState("");
  const [balls, setBalls] = useState([]);
  const [error, setError] = useState("");
  const [match, setMatch] = useState(null);
  const [loading, setLoading] = useState(true);
  const [connection, setConnection] = useState("connecting");
  const [inningsSummary, setInningsSummary] = useState(null);
  const [summaryError, setSummaryError] = useState("");
  const [leaderboard, setLeaderboard] = useState([]);
  const [chatMessages, setChatMessages] = useState([]);
  const [chatText, setChatText] = useState("");
  const [predictionBucket, setPredictionBucket] = useState("0-5");
  const [predictionNotice, setPredictionNotice] = useState("");
  const [submittedPrediction, setSubmittedPrediction] = useState("");
  const retryInitialization = useRef(null);
  const [summaryLoading, setSummaryLoading] = useState(true);
  const lastSeq = useRef(0);
  const feed = useRef([]);
  const predictionKey = match?.nextPredictionOver
    ? `${match.nextPredictionCycle}:${match.nextPredictionInnings}:${match.nextPredictionOver}`
    : "";
  const hasSubmittedPrediction = predictionKey !== "" && submittedPrediction === predictionKey;

  useEffect(() => {
    let active = true;
    let socket;
    let reconnectTimer;
    let stableTimer;
    let summaryTimer;
    let backoff = 500;

    function connect() {
      if (!active) return;
      const protocol = window.location.protocol === "https:" ? "wss:" : "ws:";
      socket = new WebSocket(`${protocol}//${window.location.host}/ws?matchId=demo&since=${lastSeq.current}`);
      socket.onopen = () => {
        if (!active) return;
        setConnection("live");
        setError("");
        refreshCommentary();
        refreshChat();
        refreshLeaderboard();
        stableTimer = window.setTimeout(() => { backoff = 500; }, 10000);
      };
      socket.onmessage = (event) => {
        if (!active) return;
        try {
          const message = JSON.parse(event.data);
          if (message.type === "commentary") {
            feed.current = feed.current.map((ball) => (
              ball.seq === message.seq ? { ...ball, commentary: message.text } : ball
            ));
            setBalls([...feed.current].reverse());
            return;
          }
          if (message.type === "chat") {
            setChatMessages((current) => mergeChatMessages(current, [message]));
            return;
          }
          if (message.type === "leaderboard") {
            setLeaderboard(message.entries);
            return;
          }
          if (message.type !== "ball" || !Number.isSafeInteger(message.seq)) throw new Error("Invalid ball event.");
          const ball = message;
          if (ball.seq <= lastSeq.current) return;
          if (ball.seq !== lastSeq.current + 1) {
            socket.close(4000, "Sequence gap; replay required");
            return;
          }
          lastSeq.current = ball.seq;
          feed.current = [...feed.current, ball].slice(-18);
          setBalls([...feed.current].reverse());
          setMatch((current) => current && ({
            ...current,
            cycle: ball.cycle,
            innings: ball.innings,
            runs: ball.score,
            wickets: ball.wickets,
            overs: ball.overs,
            latestSeq: ball.seq,
            striker: ball.nextStriker,
            nonStriker: ball.nextNonStriker,
            runRate: ball.runRate,
            target: ball.target,
            ...(ball.nextPredictionCycle === undefined ? {} : {
              nextPredictionCycle: ball.nextPredictionCycle,
              nextPredictionInnings: ball.nextPredictionInnings,
              nextPredictionOver: ball.nextPredictionOver,
            }),
          }));
        } catch (requestError) {
          setError(requestError.message);
          socket.close(4000, "Invalid ball event");
        }
      };
      socket.onerror = () => {
        if (active) socket.close();
      };
      socket.onclose = () => {
        window.clearTimeout(stableTimer);
        if (!active) return;
        setConnection("reconnecting");
        const delay = Math.min(30000, Math.round(backoff * (0.8 + Math.random() * 0.4)));
        backoff = Math.min(backoff * 2, 30000);
        reconnectTimer = window.setTimeout(connect, delay);
      };
    }

    async function initialize() {
      try {
        const [response, leaderboardResponse, chatResponse, summaryResponse] = await Promise.all([
          fetch(`${API}/matches`),
          fetch(`${API}/matches/demo/leaderboard`),
          fetch(`${API}/matches/demo/chat?limit=30`),
          fetch(`${API}/matches/demo/innings-summary`),
        ]);
        if (!response.ok || !leaderboardResponse.ok || !chatResponse.ok || !summaryResponse.ok) {
          throw new Error("Could not load the live match data.");
        }
        const [matches, leaderboardData, chatData, summaryData] = await Promise.all([
          response.json(),
          leaderboardResponse.json(),
          chatResponse.json(),
          summaryResponse.json(),
        ]);
        const demo = matches.find((item) => item.id === "demo");
        if (!demo) throw new Error("Demo match is unavailable.");
        const feedResponse = await fetch(`${API}/matches/demo/balls?since=${Math.max(0, demo.latestSeq - 18)}`);
        if (!feedResponse.ok) throw new Error("Could not load the ball feed.");
        const commentaryResponse = await fetch(`${API}/matches/demo/commentary?since=${Math.max(0, demo.latestSeq - 18)}`);
        if (!commentaryResponse.ok) throw new Error("Could not load match commentary.");
        const data = await feedResponse.json();
        const commentaryData = await commentaryResponse.json();
        if (!active) return;
        setMatch(demo);
        setLoading(false);
        setLeaderboard(leaderboardData);
        setChatMessages(chatData);
        setInningsSummary(summaryData);
        setSummaryLoading(false);
        setSummaryError("");
        const commentaryBySeq = new Map(commentaryData.commentary.map((item) => [item.seq, item.text]));
        feed.current = data.balls.slice(-18).map((ball) => ({
          ...ball,
          commentary: commentaryBySeq.get(ball.seq) || "",
        }));
        setBalls([...feed.current].reverse());
        lastSeq.current = feed.current.length ? feed.current[feed.current.length - 1].seq : demo.latestSeq;
        connect();
        summaryTimer = window.setInterval(refreshInningsSummary, 15000);
      } catch (requestError) {
        if (!active) return;
        setLoading(false);
        setSummaryLoading(false);
        setError(requestError.message);
        setConnection("reconnecting");
        const delay = Math.min(30000, Math.round(backoff * (0.8 + Math.random() * 0.4)));
        backoff = Math.min(backoff * 2, 30000);
        reconnectTimer = window.setTimeout(initialize, delay);
      }
    }

    retryInitialization.current = () => {
      window.clearTimeout(reconnectTimer);
      setLoading(true);
      initialize();
    };
    initialize();
    return () => {
      active = false;
      window.clearTimeout(reconnectTimer);
      window.clearTimeout(stableTimer);
      window.clearInterval(summaryTimer);
      retryInitialization.current = null;
      socket?.close(1000, "Page closed");
    };
  }, []);

  async function refreshInningsSummary() {
    try {
      const response = await fetch(`${API}/matches/demo/innings-summary`);
      if (!response.ok) throw new Error(`Could not load innings summary (HTTP ${response.status}).`);
      setInningsSummary(await response.json());
      setSummaryError("");
      setSummaryLoading(false);
    } catch (requestError) {
      setSummaryError(requestError.message);
      setSummaryLoading(false);
    }
  }

  async function refreshChat() {
    try {
      const response = await fetch(`${API}/matches/demo/chat?limit=30`);
      if (!response.ok) return;
      const messages = await response.json();
      setChatMessages((current) => mergeChatMessages(current, messages));
    } catch (requestError) {
      setError(requestError.message);
    }
  }

  async function refreshCommentary() {
    try {
      const response = await fetch(`${API}/matches/demo/commentary?since=${Math.max(0, lastSeq.current - 18)}`);
      if (!response.ok) return;
      const data = await response.json();
      const commentaryBySeq = new Map(data.commentary.map((item) => [item.seq, item.text]));
      feed.current = feed.current.map((ball) => ({
        ...ball,
        commentary: commentaryBySeq.get(ball.seq) || ball.commentary || "",
      }));
      setBalls([...feed.current].reverse());
    } catch (requestError) {
      setError(requestError.message);
    }
  }

  async function refreshLeaderboard() {
    try {
      const response = await fetch(`${API}/matches/demo/leaderboard`);
      if (!response.ok) return;
      setLeaderboard(await response.json());
    } catch (requestError) {
      setError(requestError.message);
    }
  }

  async function submitAuth(event) {
    event.preventDefault();
    setError("");
    try {
      const path = authMode === "signup" ? "signup" : "login";
      const payload = authMode === "signup" ? { email, password, name } : { email, password };
      const response = await fetch(`${API}/auth/${path}`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload),
      });
      const result = await response.json().catch(() => null);
      if (!response.ok) {
        const detail = result?.detail || result?.message || result?.title;
        throw new Error(detail || `Authentication request failed (HTTP ${response.status}).`);
      }
      if (!result?.token || !result?.user) {
        throw new Error("The server returned an invalid authentication response.");
      }
      localStorage.setItem("krikbuzz-token", result.token);
      localStorage.setItem("krikbuzz-user", JSON.stringify(result.user));
      setToken(result.token);
      setUser(result.user);
      setPassword("");
    } catch (requestError) {
      setError(requestError.message);
    }
  }

  async function simulateBall() {
    setError("");
    try {
      const response = await fetch(`${API}/matches/demo/simulate`, {
        method: "POST",
        headers: { Authorization: `Bearer ${token}` },
      });
      if (!response.ok) throw new Error(response.status === 403 ? "Admin access is required." : "Could not bowl a ball.");
    } catch (requestError) {
      setError(requestError.message);
    }
  }

  async function submitPrediction(event) {
    event.preventDefault();
    if (!token || !match?.nextPredictionOver) {
      setError("Sign in and wait for an open over to make a prediction.");
      return;
    }
    setError("");
    setPredictionNotice("");
    try {
      const response = await fetch(`${API}/matches/demo/predictions`, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${token}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          innings: match.nextPredictionInnings,
          over: match.nextPredictionOver,
          bucket: predictionBucket,
        }),
      });
      const result = await response.json().catch(() => null);
      if (!response.ok) {
        throw new Error(result?.detail || result?.message || `Prediction failed (HTTP ${response.status}).`);
      }
      setSubmittedPrediction(`${result.cycle}:${result.innings}:${result.over}`);
      setPredictionNotice(`Prediction locked for over ${result.over}.`);
    } catch (requestError) {
      setError(requestError.message);
    }
  }

  async function sendChatMessage(event) {
    event.preventDefault();
    if (!token) {
      setError("Sign in to join the chat.");
      return;
    }
    setError("");
    try {
      const response = await fetch(`${API}/matches/demo/chat`, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${token}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({ text: chatText }),
      });
      const result = await response.json().catch(() => null);
      if (!response.ok) {
        throw new Error(result?.detail || result?.message || `Chat failed (HTTP ${response.status}).`);
      }
      setChatText("");
    } catch (requestError) {
      setError(requestError.message);
    }
  }

  function logout() {
    localStorage.removeItem("krikbuzz-token");
    localStorage.removeItem("krikbuzz-user");
    setToken("");
    setUser(null);
  }

  return (
    <main className="shell">
      <a className="skip-link" href="#main-content">Skip to match content</a>
      <header className="topbar">
        <a className="brand" href="/" aria-label="Krikbuzz home">
          <span className="brand-mark">K</span>
          <span>krik<span className="brand-accent">buzz</span></span>
          <span className="live-tag">LIVE</span>
        </a>
        <div className="account">
          {user ? (
            <>
              <span className="user-name">{user.name}</span>
              <button className="quiet-button" onClick={logout}>Sign out</button>
            </>
          ) : (
            <button className="quiet-button" onClick={() => document.getElementById("auth")?.scrollIntoView({ behavior: "smooth" })}>
              Sign in
            </button>
          )}
        </div>
      </header>

      <section className="hero" id="main-content">
        <div className="eyebrow"><span className="pulse" /> LIVE MATCH CENTRE</div>
        <h1>Every ball.<br /><span>Every moment.</span></h1>
        <p>A front-row seat to the game, wherever you are.</p>
      </section>

      <section className="score-card" aria-label="Live scoreboard" aria-busy={loading}>
        <div className="match-heading">
          <div className="match-label"><span className="pulse" /> INTERNATIONAL · DEMO MATCH</div>
          <span className="match-status" role="status" aria-live="polite">
            {loading ? "LOADING" : connection === "live" ? "LIVE" : "RECONNECTING"}
          </span>
        </div>
        <div className="teams">
          <div className="team">
            <div className="team-badge badge-hawks">HH</div>
            <div><h2>{match?.homeTeam || "Harbour Hawks"}</h2><p>HOME</p></div>
          </div>
          <div className="score">
            <strong aria-live="polite">{match ? `${match.runs}/${match.wickets}` : "—/—"}</strong>
            <span>OVERS {match?.overs || "0.0"} · RR {Number(match?.runRate || 0).toFixed(2)}</span>
          </div>
          <div className="team team-away">
            <div className="team-badge badge-strikers">VS</div>
            <div><h2>{match?.awayTeam || "Valley Strikers"}</h2><p>AWAY</p></div>
          </div>
        </div>
        <div className="innings-note">
          <span className="innings-dot" />
          {loading ? "LOADING SCORE" : match?.innings === 2 ? "2ND INNINGS" : "1ST INNINGS"}
          {match?.target ? ` · TARGET ${match.target}` : ""}
          <span className="note-divider">·</span> LIVE WEBSOCKET
        </div>
        {user?.role === "ADMIN" && <button className="admin-button" onClick={simulateBall}>Bowl one ball</button>}
      </section>

      <section className="innings-summary" aria-labelledby="innings-summary-title" aria-busy={summaryLoading}>
        <div className="section-title">
          <div><span className="section-kicker">INNINGS IN FOCUS</span><h2 id="innings-summary-title">Innings summary</h2></div>
          {inningsSummary && <span className="feed-count">INNINGS {inningsSummary.innings} · {inningsSummary.runs}/{inningsSummary.wickets} · {inningsSummary.overs} OVERS</span>}
        </div>
        {summaryError ? (
          <div className="summary-state" role="status">
            {summaryError} <button type="button" className="quiet-button" onClick={refreshInningsSummary}>Retry</button>
          </div>
        ) : summaryLoading ? (
          <p className="summary-state" role="status">Loading innings highlights…</p>
        ) : (
          <div className="highlight-grid">
            {inningsSummary.highlights.map((highlight) => (
              <article className="highlight-card" key={highlight.label}>
                <span className="section-kicker">{highlight.label}</span>
                <strong>{highlight.value}</strong>
              </article>
            ))}
          </div>
        )}
      </section>

      <div className="content-grid">
        <section className="feed-panel">
          <div className="section-title">
            <div><span className="section-kicker">BALL BY BALL</span><h2>Live feed</h2></div>
            <span className="feed-count">{balls.length} RECENT</span>
          </div>
          <div className="feed-list">
            {balls.length === 0 && loading ? (
              <div className="empty-feed" role="status">Loading the live ball feed…</div>
            ) : balls.length === 0 && error ? (
              <div className="empty-feed" role="status">The live feed is unavailable. Reconnecting…</div>
            ) : balls.length === 0 ? (
              <div className="empty-feed">The first ball is on its way...</div>
            ) : balls.map((ball) => (
              <article className="ball-row" key={ball.seq}>
                <span className={`ball-result ${ball.runs === 4 || ball.runs === 6 ? "boundary" : ""}`}>
                  {ball.runs === 0 ? "·" : ball.runs}
                </span>
                <div className="ball-copy">
                  <strong>{ball.description}</strong>
                  <span>{ball.batter} <i>vs</i> {ball.bowler}</span>
                  {ball.commentary && <span className="ball-commentary">{ball.commentary}</span>}
                </div>
                <span className="ball-over">{ball.over}.{ball.ball}</span>
              </article>
            ))}
          </div>
        </section>

        <aside className="side-column">
          <section className="login-card" id="auth">
            <div className="section-kicker">{user ? "YOUR ACCOUNT" : "JOIN THE MATCH"}</div>
            {user ? (
              <>
                <h2>Welcome, {user.name}.</h2>
                <p>You’re following the game live. Your role is {user.role.toLowerCase()}.</p>
              </>
            ) : (
              <>
                <h2>{authMode === "login" ? "Back for more?" : "Join the crowd."}</h2>
                <p>{authMode === "login" ? "Sign in to your Krikbuzz account." : "Create an account to follow along."}</p>
                <form onSubmit={submitAuth}>
                  {authMode === "signup" && (
                    <label>Your name<input value={name} onChange={(event) => setName(event.target.value)} autoComplete="name" required maxLength={120} /></label>
                  )}
                  <label>Email address<input type="email" value={email} onChange={(event) => setEmail(event.target.value)} autoComplete="email" required /></label>
                  <label>Password<input type="password" value={password} onChange={(event) => setPassword(event.target.value)} autoComplete={authMode === "login" ? "current-password" : "new-password"} required minLength={8} /></label>
                  <button className="submit-button" type="submit">{authMode === "login" ? "Sign in" : "Create account"} <span>→</span></button>
                </form>
                <button className="mode-toggle" onClick={() => setAuthMode(authMode === "login" ? "signup" : "login")}>
                  {authMode === "login" ? "New here? Create an account" : "Already have an account? Sign in"}
                </button>
              </>
            )}
          </section>
          <section className="about-card">
            <span className="about-icon">✳</span>
            <h3>The game, in real time.</h3>
            <p>A fresh delivery every 2.5 seconds. The score and ball feed stay in sync as the match unfolds.</p>
          </section>
        </aside>
      </div>
      <section className="gameplay-grid">
        <article className="gameplay-card">
          <div className="section-kicker">PREDICT THE OVER</div>
          <h2>{match?.nextPredictionOver ? `Over ${match.nextPredictionOver}` : "No open over"}</h2>
          <p>
            {match?.nextPredictionOver
              ? `Innings ${match.nextPredictionInnings}. Predictions lock as soon as the over starts.`
              : "Predictions reopen when the next innings begins."}
          </p>
          {user ? (
            <form className="prediction-form" onSubmit={submitPrediction}>
              <label htmlFor="prediction-bucket">Total runs in the over</label>
              <select
                id="prediction-bucket"
                value={predictionBucket}
                onChange={(event) => setPredictionBucket(event.target.value)}
              >
                <option value="0-5">0–5 runs</option>
                <option value="6-10">6–10 runs</option>
                <option value="11+">11+ runs</option>
              </select>
              <button
                className="submit-button"
                type="submit"
                disabled={!match?.nextPredictionOver || hasSubmittedPrediction}
              >
                {hasSubmittedPrediction ? "Prediction locked" : "Lock prediction"} <span>→</span>
              </button>
              <span className="form-note" aria-live="polite">{predictionNotice}</span>
            </form>
          ) : (
            <p className="form-note">Sign in to make one prediction per over.</p>
          )}
          <span className="scoring-note">10 points exact · 3 points for an adjacent bucket</span>
        </article>

        <article className="gameplay-card">
          <div className="section-kicker">MATCH STANDINGS</div>
          <h2>Leaderboard</h2>
          <div className="leaderboard-list">
            {leaderboard.length === 0 ? (
              <p className="form-note">Scores appear when an over finishes.</p>
            ) : leaderboard.map((entry) => (
              <div className="leaderboard-row" key={entry.userId}>
                <span className="leaderboard-rank">{entry.rank}</span>
                <span className="leaderboard-name">{entry.name}</span>
                <strong>{entry.points}<small> pts</small></strong>
              </div>
            ))}
          </div>
        </article>

        <article className="gameplay-card chat-card">
          <div className="section-kicker">SUPPORTERS’ CHAT</div>
          <h2>Match chat</h2>
          <div className="chat-list" aria-live="polite">
            {chatMessages.length === 0 ? (
              <p className="form-note">Be the first to join the conversation.</p>
            ) : chatMessages.map((message) => (
              <div className="chat-message" key={message.id}>
                <strong>{message.name}</strong>
                <span>{message.text}</span>
              </div>
            ))}
          </div>
          {user ? (
            <form className="chat-form" onSubmit={sendChatMessage}>
              <input
                aria-label="Chat message"
                value={chatText}
                onChange={(event) => setChatText(event.target.value)}
                placeholder="Say something about the match"
                maxLength={500}
                required
              />
              <button type="submit" disabled={!chatText.trim()}>Send</button>
            </form>
          ) : (
            <p className="form-note">Sign in to send a message.</p>
          )}
          <span className="scoring-note">5 messages per 10 seconds</span>
        </article>
      </section>
      {error && (
        <div className="error-banner" role="alert">
          <span>{error}</span>
          {!match && <button type="button" onClick={() => retryInitialization.current?.()}>Retry</button>}
        </div>
      )}
      <footer><span>KRiKBUZZ LIVE</span><span>MADE FOR THE LOVE OF THE GAME</span></footer>
    </main>
  );
}
