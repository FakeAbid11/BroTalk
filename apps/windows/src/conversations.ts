import { mergeMessages, messageOrder, type Message, type MessagePosition } from "../../../packages/contracts";

export type Conversation = {
  messages: Message[];
  draft: string;
  draftRevision: number;
  restoredDraftId?: string;
  replyId?: string;
  more: boolean;
  syncRevision?: number;
  oldestPageRow?: MessagePosition;
};
/** Server catch-up progress is separate from optimistic sends and history pages. */
export class Conversations {
  private accounts = new Map<string, Map<string, Conversation>>();
  get(account: string, peer: string): Conversation {
    let peers = this.accounts.get(account);
    if (!peers) this.accounts.set(account, peers = new Map());
    let conversation = peers.get(peer);
    if (!conversation) peers.set(peer, conversation = {
      messages: [], draft: "", draftRevision: 0, more: true,
    });
    return conversation;
  }
  clear() { this.accounts.clear(); }
  reply(account: string, peer: string, id?: string) {
    const conversation = this.get(account, peer);
    conversation.replyId = id;
    conversation.restoredDraftId = undefined;
    conversation.draftRevision++;
  }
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
      item.id === conversation.restoredDraftId && !item.pending && !item.failed)) {
      this.draft(account, peer, "");
      this.reply(account, peer);
    }
    conversation.messages = mergeMessages(conversation.messages, messages);
  }
  // A change to a message older than the loaded window can refresh a quote,
  // but must not make "Load earlier" skip the gap before that message.
  visible(account: string, peer: string) {
    const { messages, oldestPageRow, more } = this.get(account, peer);
    if (!more || !oldestPageRow) return messages;
    return messages.filter((row) => row.pending || row.failed || messageOrder(row, oldestPageRow) >= 0);
  }
  history(account: string, peer: string, messages: Message[]) {
    const conversation = this.get(account, peer);
    this.merge(account, peer, messages);
    conversation.more = messages.length === 50;
    conversation.oldestPageRow = conversation.more ?
      { id: messages[0].id, created_at: messages[0].created_at } : undefined;
  }
  confirmed(account: string, peer: string, messages: Message[], initial = false) {
    const conversation = this.get(account, peer);
    if (initial) this.history(account, peer, messages);
    else if (messages.length) this.merge(account, peer, messages);
    conversation.syncRevision = Math.max(conversation.syncRevision ?? 0,
      initial ? messages[0]?.sync_revision ?? 0 : 0,
      ...messages.map((row) => row.revision ?? 0));
  }
  failed(account: string, peer: string, message: Message, clearedDraftRevision?: number) {
    const conversation = this.get(account, peer);
    if (conversation.messages.some((item) => item.id === message.id && !item.pending && !item.failed))
      return false;
    this.merge(account, peer, [{ ...message, pending: false, failed: true }]);
    // Preserve typing that happened after Send, including typing and clearing again.
    if (clearedDraftRevision !== undefined && conversation.draftRevision === clearedDraftRevision && !conversation.draft) {
      this.draft(account, peer, message.body);
      this.reply(account, peer, message.reply_to ?? undefined);
      conversation.restoredDraftId = message.id;
    }
    return true;
  }
}
