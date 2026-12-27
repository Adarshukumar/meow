export type Severity = 'critical' | 'high' | 'medium' | 'low' | 'info';
export type Status = 'open' | 'investigating' | 'confirmed' | 'fixed' | 'false_positive';
export type Category = 'security' | 'privacy' | 'architecture' | 'behavior' | 'performance';

export interface Target {
  id: string;
  name: string;
  fileName: string;
  sha256: string;
  sizeBytes: number;
  format: string;
  tags: string[];
  notes: string;
  createdAt: string;
}

export interface HistoryEntry {
  at: string;
  from: Status | null;
  to: Status;
  note: string;
}

export interface Finding {
  id: string;
  targetId: string;
  title: string;
  category: Category;
  severity: Severity;
  status: Status;
  location: string;
  description: string;
  evidence: string;
  tags: string[];
  createdAt: string;
  updatedAt: string;
  history: HistoryEntry[];
}

export interface AppState {
  targets: Target[];
  findings: Finding[];
}

export interface FindingDraft {
  title: string;
  category: Category;
  severity: Severity;
  status: Status;
  location: string;
  description: string;
  evidence: string;
  tags: string[];
}

export interface TargetDraft {
  name: string;
  fileName: string;
  sha256: string;
  sizeBytes: number;
  format: string;
  tags: string[];
  notes: string;
}

export type FieldErrors = Partial<Record<string, string>>;
