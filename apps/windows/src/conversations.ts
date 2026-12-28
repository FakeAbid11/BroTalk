import { mergeMessages, type Message } from "../../../packages/contracts";

export type MessageCursor = { created_at: string; id: string };
export type Conversation = {
  messages: Message[];
  draft: string;
  draftRevision: number;
  restoredDraftId?: string;
  more: boolean;
  initialized: boolean;
  cursor?: MessageCursor;
};
/** Server catch-up progress is separate from optimistic sends and history pages. */
export class Conversations {
  private accounts = new Map<string, Map<string, Conversation>>();
  get(account: string, peer: string): Conversation {
    let peers = this.accounts.get(account);
    if (!peers) this.accounts.set(account, peers = new Map());
    let conversation = peers.get(peer);
    if (!conversation) peers.set(peer, conversation = {
      messages: [], draft: "", draftRevision: 0, more: true, initialized: false,
    });
    return conversation;
  }
  clear() { this.accounts.clear(); }
  draft(account: string, peer: string, text: string) {
    const conversation = this.get(account, peer);
    conversation.restoredDraftId = undefined;
    conversation.draft = text;
    conversation.draftRevision++;
  }
  merge(account: string, peer: string, messages: Message[]) {
    const conversation = this.get(account, peer);
    // A timed-out send may already have committed. Only clear the draft we
    // restored for that exact message, never text the user edited afterwards.
    if (conversation.restoredDraftId && messages.some((item) =>
      item.id === conversation.restoredDraftId && !item.pending && !item.failed))
      this.draft(account, peer, "");
    conversation.messages = mergeMessages(conversation.messages, messages);
  }
  confirmed(account: string, peer: string, messages: Message[], initial = false) {
    const conversation = this.get(account, peer);
    this.merge(account, peer, messages);
    const last = messages.filter((message) => !message.pending && !message.failed).at(-1);
    if (last) conversation.cursor = { created_at: last.created_at, id: last.id };
    else if (initial) conversation.cursor = { created_at: "1970-01-01T00:00:00.000Z", id: "00000000-0000-0000-0000-000000000000" };
    conversation.initialized = true;
    if (initial) conversation.more = messages.length === 50;
  }
  failed(account: string, peer: string, message: Message, clearedDraftRevision?: number) {
    const conversation = this.get(account, peer);
    if (conversation.messages.some((item) => item.id === message.id && !item.pending && !item.failed))
      return false;
    this.merge(account, peer, [{ ...message, pending: false, failed: true }]);
    // Preserve typing that happened after Send, including typing and clearing again.
    if (clearedDraftRevision !== undefined && conversation.draftRevision === clearedDraftRevision && !conversation.draft) {
      this.draft(account, peer, message.body);
      conversation.restoredDraftId = message.id;
    }
    return true;
  }
}
