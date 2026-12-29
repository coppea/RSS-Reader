import { useState, type FormEvent } from 'react';
import { api, ApiError } from '../api';

interface LoginViewProps {
  onSuccess: () => void;
}

export function LoginView({ onSuccess }: LoginViewProps) {
  const [token, setToken] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    const trimmed = token.trim();
    if (!trimmed) {
      setError('请输入访问 Token');
      return;
    }
    setLoading(true);
    setError(null);
    try {
      await api.login(trimmed);
      onSuccess();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : '登录失败');
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="login-page">
      <form className="login-card" onSubmit={handleSubmit}>
        <img src="/icon-192.png" alt="RSS" className="login-logo" width={56} height={56} />
        <h1>RSS 阅读器</h1>
        <p className="login-sub">单用户自建实例，请输入环境变量中的 APP_TOKEN</p>
        <input
          type="password"
          className="input"
          placeholder="APP_TOKEN"
          value={token}
          onChange={(e) => setToken(e.target.value)}
          autoFocus
          autoComplete="current-password"
        />
        {error && <div className="form-error">{error}</div>}
        <button type="submit" className="btn btn-accent login-btn" disabled={loading}>
          {loading ? '验证中…' : '登录'}
        </button>
      </form>
    </div>
  );
}
