package com.example.EPustok.demo;

import java.util.List;

/** The fixed demo accounts, categories and new-book catalog. Names, shops, addresses and prices are invented. */
final class DemoData {
    static final String DOMAIN = "@demo.pustok.local";
    /** Presence of this account means the demo data is already in the database. */
    static final String ADMIN = "admin" + DOMAIN;
    /** Default sign-in password of every demo account; DEMO_PASSWORD overrides it. Demo use only. */
    static final String DEFAULT_PASSWORD = "PustokDemo-2026";
    static final String PHONE = "01700-000000";

    record Account(String key, String name) {
        String email() {
            return key + DOMAIN;
        }
    }

    /** An account that applies to sell. */
    record Applicant(Account account, String shop, String address) {}

    record NewBook(String seller, String title, String author, String price, int stock, String category) {}

    static final List<Applicant> APPROVED_MERCHANTS = List.of(
            applicant("seller1", "Farhana Rahman", "Nilkhet Book House", "12 Nilkhet Market, Dhaka"),
            applicant("seller2", "Tanvir Ahmed", "Boi Bazar", "45 Banglabazar, Dhaka"),
            applicant("seller3", "Nusrat Jahan", "Campus Textbooks", "KUET Road, Khulna"),
            applicant("seller4", "Imran Hossain", "Little Readers Corner", "8 Zindabazar, Sylhet"));

    static final List<Applicant> PENDING_APPLICANTS = List.of(
            applicant("applicant1", "Rakib Hasan", "Rakib's Rare Reads", "22 New Market, Rajshahi"),
            applicant("applicant2", "Sadia Islam", "Sadia's Book Nook", "5 GEC Circle, Chattogram"));

    static final Applicant REJECTED_APPLICANT =
            applicant("rejected", "Mahmud Karim", "Karim Traders", "17 Station Road, Mymensingh");

    static final List<Account> BUYERS = List.of(
            new Account("buyer1", "Ayesha Siddiqua"),
            new Account("buyer2", "Rafiul Alam"),
            new Account("buyer3", "Mitu Akter"),
            new Account("buyer4", "Shakib Noor"),
            new Account("buyer5", "Priya Das"),
            new Account("buyer6", "Arif Chowdhury"));

    /** Lists a used book and is then disabled, so the listing is hidden from the catalog. */
    static final Account DISABLED = new Account("disabled", "Jamil Uddin");

    static final List<String> CATEGORIES = List.of("Bangla Literature", "Fiction", "Textbooks", "Science", "History",
            "Self-Help", "Business", "Children");

    static final List<NewBook> BOOKS = List.of(
            book("seller1", "Pather Panchali", "Bibhutibhushan Bandyopadhyay", "350.00", 14, "Bangla Literature"),
            book("seller1", "Gitanjali", "Rabindranath Tagore", "220.00", 20, "Bangla Literature"),
            book("seller1", "Shesher Kobita", "Rabindranath Tagore", "240.00", 9, "Bangla Literature"),
            book("seller1", "Debdas", "Sarat Chandra Chattopadhyay", "200.00", 0, "Bangla Literature"),
            book("seller1", "Nondito Noroke", "Humayun Ahmed", "180.00", 15, "Bangla Literature"),
            book("seller1", "Joshna O Jononir Golpo", "Humayun Ahmed", "650.00", 7, "Bangla Literature"),
            book("seller1", "Lalsalu", "Syed Waliullah", "210.00", 10, "Bangla Literature"),
            book("seller1", "Chander Pahar", "Bibhutibhushan Bandyopadhyay", "260.00", 13, "Bangla Literature"),
            book("seller1", "Pride and Prejudice", "Jane Austen", "390.00", 12, "Fiction"),
            book("seller1", "To Kill a Mockingbird", "Harper Lee", "450.00", 8, "Fiction"),
            book("seller1", "Nineteen Eighty-Four", "George Orwell", "400.00", 11, "Fiction"),
            book("seller1", "The Old Man and the Sea", "Ernest Hemingway", "300.00", 0, "Fiction"),
            book("seller2", "Sapiens", "Yuval Noah Harari", "850.00", 10, "History"),
            book("seller2", "The Silk Roads", "Peter Frankopan", "900.00", 6, "History"),
            book("seller2", "A History of Bangladesh", "Willem van Schendel", "1100.00", 5, "History"),
            book("seller2", "Guns, Germs, and Steel", "Jared Diamond", "780.00", 0, "History"),
            book("seller2", "Atomic Habits", "James Clear", "600.00", 25, "Self-Help"),
            book("seller2", "Deep Work", "Cal Newport", "520.00", 14, "Self-Help"),
            book("seller2", "Thinking, Fast and Slow", "Daniel Kahneman", "720.00", 9, "Self-Help"),
            book("seller2", "The Lean Startup", "Eric Ries", "640.00", 8, "Business"),
            book("seller2", "Zero to One", "Peter Thiel", "560.00", 12, "Business"),
            book("seller2", "Poor Economics", "Abhijit Banerjee and Esther Duflo", "690.00", 7, "Business"),
            book("seller3", "Introduction to Algorithms", "Cormen, Leiserson, Rivest and Stein", "1450.00", 8, "Textbooks"),
            book("seller3", "Operating System Concepts", "Silberschatz, Galvin and Gagne", "1200.00", 6, "Textbooks"),
            book("seller3", "Database System Concepts", "Silberschatz, Korth and Sudarshan", "1150.00", 7, "Textbooks"),
            book("seller3", "Computer Networking: A Top-Down Approach", "Kurose and Ross", "1100.00", 5, "Textbooks"),
            book("seller3", "Clean Code", "Robert C. Martin", "950.00", 10, "Textbooks"),
            book("seller3", "Design Patterns", "Gamma, Helm, Johnson and Vlissides", "1050.00", 4, "Textbooks"),
            book("seller3", "Software Engineering", "Ian Sommerville", "990.00", 0, "Textbooks"),
            book("seller3", "Discrete Mathematics and Its Applications", "Kenneth H. Rosen", "1250.00", 9, "Textbooks"),
            book("seller3", "A Brief History of Time", "Stephen Hawking", "550.00", 15, "Science"),
            book("seller3", "Cosmos", "Carl Sagan", "620.00", 10, "Science"),
            book("seller3", "The Selfish Gene", "Richard Dawkins", "580.00", 8, "Science"),
            book("seller3", "The Feynman Lectures on Physics", "Richard Feynman", "1600.00", 3, "Science"),
            book("seller4", "Charlotte's Web", "E. B. White", "320.00", 12, "Children"),
            book("seller4", "Matilda", "Roald Dahl", "340.00", 10, "Children"),
            book("seller4", "The Little Prince", "Antoine de Saint-Exupery", "280.00", 18, "Children"),
            book("seller4", "Abol Tabol", "Sukumar Ray", "190.00", 16, "Children"),
            book("seller4", "Thakurmar Jhuli", "Dakshinaranjan Mitra Majumder", "250.00", 11, "Children"),
            book("seller4", "Tuntunir Boi", "Upendrakishore Ray Chowdhury", "170.00", 14, "Children"),
            book("seller4", "Harry Potter and the Philosopher's Stone", "J. K. Rowling", "700.00", 9, "Children"),
            book("seller4", "The Jungle Book", "Rudyard Kipling", "300.00", 0, "Children"));

    private DemoData() {}

    private static Applicant applicant(String key, String name, String shop, String address) {
        return new Applicant(new Account(key, name), shop, address);
    }

    private static NewBook book(String seller, String title, String author, String price, int stock, String category) {
        return new NewBook(seller, title, author, price, stock, category);
    }
}
