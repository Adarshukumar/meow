import { useState } from 'react';
import {
  CATEGORIES, FORMATS, LABELS, SEVERITIES, STATUSES, normalizeTags, validateFinding, validateTarget,
} from '../domain';
import type { Category, Finding, FindingDraft, FieldErrors, Severity, Status, Target, TargetDraft } from '../types';
import { Field, Modal } from './ui';

/* ---------- Finding editor ---------- */

interface FindingEditorProps {
  finding?: Finding;
  onSave: (draft: FindingDraft, note: string) => void;
  onDelete?: () => void;
  onClose: () => void;
}

interface FindingForm extends Omit<FindingDraft, 'tags'> {
  tagsText: string;
}

export function FindingEditor({ finding, onSave, onDelete, onClose }: FindingEditorProps) {
  const [form, setForm] = useState<FindingForm>(() => ({
    title: finding?.title ?? '',
    category: finding?.category ?? 'security',
    severity: finding?.severity ?? 'medium',
    status: finding?.status ?? 'open',
    location: finding?.location ?? '',
    description: finding?.description ?? '',
    evidence: finding?.evidence ?? '',
    tagsText: finding?.tags.join(', ') ?? '',
  }));
  const [note, setNote] = useState('');
  const [errors, setErrors] = useState<FieldErrors>({});
  const [confirmDelete, setConfirmDelete] = useState(false);

  const set = <K extends keyof FindingForm>(k: K, v: FindingForm[K]) => setForm((f) => ({ ...f, [k]: v }));
  const statusChanged = finding ? finding.status !== form.status : false;

  const submit = () => {
    const draft: FindingDraft = {
      title: form.title,
      category: form.category as Category,
      severity: form.severity as Severity,
      status: form.status as Status,
      location: form.location,
      description: form.description,
      evidence: form.evidence,
      tags: normalizeTags(form.tagsText),
    };
    const errs = validateFinding(draft);
    setErrors(errs);
    if (Object.keys(errs).length) return;
    if (statusChanged && !note.trim()) {
      setErrors({ note: 'Add a short reason for the status change.' });
      return;
    }
    onSave(draft, note);
  };

  return (
    <Modal
      title={finding ? 'Edit finding' : 'New finding'}
      onClose={onClose}
      wide
      footer={
        <>
          {onDelete && (
            confirmDelete
              ? <button className="btn danger" onClick={onDelete}>Yes, delete permanently</button>
              : <button className="btn ghost danger-text" onClick={() => setConfirmDelete(true)}>Delete</button>
          )}
          <span className="grow" />
          <button className="btn ghost" onClick={onClose}>Cancel</button>
          <button className="btn primary" onClick={submit}>{finding ? 'Save changes' : 'Create finding'}</button>
        </>
      }
    >
      <form className="form-grid" onSubmit={(e) => { e.preventDefault(); submit(); }}>
        <Field label="Title" error={errors.title} wide>
          <input className="input" autoFocus value={form.title} maxLength={200}
            placeholder="e.g. Debug logging enabled in release build"
            onChange={(e) => set('title', e.target.value)} />
        </Field>
        <Field label="Severity" error={errors.severity}>
          <select className="input" value={form.severity} onChange={(e) => set('severity', e.target.value as Severity)}>
            {SEVERITIES.map((s) => <option key={s} value={s}>{LABELS.severity[s]}</option>)}
          </select>
        </Field>
        <Field label="Status" error={errors.status}>
          <select className="input" value={form.status} onChange={(e) => set('status', e.target.value as Status)}>
            {STATUSES.map((s) => <option key={s} value={s}>{LABELS.status[s]}</option>)}
          </select>
        </Field>
        <Field label="Category" error={errors.category}>
          <select className="input" value={form.category} onChange={(e) => set('category', e.target.value as Category)}>
            {CATEGORIES.map((c) => <option key={c} value={c}>{LABELS.category[c]}</option>)}
          </select>
        </Field>
        <Field label="Location" error={errors.location} hint="File, class, function or address">
          <input className="input" value={form.location} onChange={(e) => set('location', e.target.value)} />
        </Field>
        <Field label="Description" error={errors.description} wide>
          <textarea className="input" rows={4} value={form.description} onChange={(e) => set('description', e.target.value)} />
        </Field>
        <Field label="Evidence" error={errors.evidence} hint="Paste the output or observation that supports this finding" wide>
          <textarea className="input mono" rows={5} value={form.evidence} onChange={(e) => set('evidence', e.target.value)} />
        </Field>
        <Field label="Tags" error={errors.tags} hint="Comma separated, up to 10" wide>
          <input className="input" value={form.tagsText} onChange={(e) => set('tagsText', e.target.value)} />
        </Field>
        {statusChanged && (
          <Field label="Reason for status change" error={errors.note} wide>
            <input className="input" value={note} placeholder={`Why is this now ${LABELS.status[form.status as Status]}?`}
              onChange={(e) => setNote(e.target.value)} />
          </Field>
        )}
        {finding && finding.history.length > 0 && (
          <div className="history wide">
            <span className="field-label">History</span>
            <ol>
              {[...finding.history].reverse().map((h, i) => (
                <li key={i}>
                  <span className="muted small">{new Date(h.at).toLocaleString()}</span>{' '}
                  {h.from ? `${LABELS.status[h.from]} → ` : ''}<strong>{LABELS.status[h.to]}</strong>
                  {h.note && <span className="muted"> — {h.note}</span>}
                </li>
              ))}
            </ol>
          </div>
        )}
      </form>
    </Modal>
  );
}

/* ---------- Target editor ---------- */

interface TargetEditorProps {
  target?: Target;
  onSave: (draft: TargetDraft) => void;
  onClose: () => void;
}

export function TargetEditor({ target, onSave, onClose }: TargetEditorProps) {
  const [form, setForm] = useState({
    name: target?.name ?? '',
    fileName: target?.fileName ?? '',
    sha256: target?.sha256 ?? '',
    sizeBytes: String(target?.sizeBytes ?? 0),
    format: target?.format ?? 'apk',
    tagsText: target?.tags.join(', ') ?? '',
    notes: target?.notes ?? '',
  });
  const [errors, setErrors] = useState<FieldErrors>({});
  const set = <K extends keyof typeof form>(k: K, v: (typeof form)[K]) => setForm((f) => ({ ...f, [k]: v }));

  const submit = () => {
    const draft: TargetDraft = {
      name: form.name,
      fileName: form.fileName,
      sha256: form.sha256,
      sizeBytes: form.sizeBytes.trim() === '' ? NaN : Number(form.sizeBytes),
      format: form.format,
      tags: normalizeTags(form.tagsText),
      notes: form.notes,
    };
    const errs = validateTarget(draft);
    setErrors(errs);
    if (Object.keys(errs).length) return;
    onSave(draft);
  };

  return (
    <Modal
      title={target ? 'Edit target' : 'New target'}
      onClose={onClose}
      wide
      footer={
        <>
          <span className="grow" />
          <button className="btn ghost" onClick={onClose}>Cancel</button>
          <button className="btn primary" onClick={submit}>{target ? 'Save changes' : 'Add target'}</button>
        </>
      }
    >
      <form className="form-grid" onSubmit={(e) => { e.preventDefault(); submit(); }}>
        <Field label="Name" error={errors.name} wide>
          <input className="input" autoFocus value={form.name} placeholder="e.g. Checkout app 4.2.0 (Android)"
            onChange={(e) => set('name', e.target.value)} />
        </Field>
        <Field label="File name" error={errors.fileName}>
          <input className="input" value={form.fileName} onChange={(e) => set('fileName', e.target.value)} />
        </Field>
        <Field label="Format" error={errors.format}>
          <select className="input" value={form.format} onChange={(e) => set('format', e.target.value)}>
            {FORMATS.map((f) => <option key={f} value={f}>{f}</option>)}
          </select>
        </Field>
        <Field label="SHA-256" error={errors.sha256} hint="Optional. Used to tie reports to an exact build" wide>
          <input className="input mono" value={form.sha256} placeholder="64 hex characters"
            onChange={(e) => set('sha256', e.target.value)} />
        </Field>
        <Field label="Size (bytes)" error={errors.sizeBytes}>
          <input className="input" inputMode="numeric" value={form.sizeBytes}
            onChange={(e) => set('sizeBytes', e.target.value.replace(/[^0-9]/g, ''))} />
        </Field>
        <Field label="Tags" error={errors.tags} hint="Comma separated">
          <input className="input" value={form.tagsText} onChange={(e) => set('tagsText', e.target.value)} />
        </Field>
        <Field label="Notes" error={errors.notes} wide>
          <textarea className="input" rows={4} value={form.notes} onChange={(e) => set('notes', e.target.value)} />
        </Field>
      </form>
    </Modal>
  );
}
