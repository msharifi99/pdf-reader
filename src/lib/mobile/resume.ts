/** localStorage key holding the id of the book that was open when the process last ran (cleared when the reader closes). */
export const RESUME_KEY = 'quire.resume';

/** The book to resume, read once when the app starts (before the reader's effect clears the key). */
export const boot: { resume: string | null } = { resume: (() => {
  try {
    return localStorage.getItem(RESUME_KEY);
  } catch {
    return null;
  }
})() };
